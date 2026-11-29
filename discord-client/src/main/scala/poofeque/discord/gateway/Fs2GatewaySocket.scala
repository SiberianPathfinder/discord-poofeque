package poofeque.discord.gateway

import cats.syntax.eq.*
import cats.effect.std.{Mutex, Random}
import cats.effect.{Async, MonadCancelThrow, Resource}
import cats.{Functor, MonadThrow}
import cats.syntax.applicativeError.*
import cats.syntax.flatMap.*
import cats.syntax.functor.*
import com.comcast.ip4s.{Host, Port, SocketAddress}
import fs2.io.net.tls.TLSParameters
import javax.net.ssl.SNIHostName
import fs2.io.net.{Network, Socket}
import fs2.{Chunk, Stream}
import org.http4s.Uri
import scodec.bits.ByteVector

/** Реализация [[GatewaySocket]] поверх fs2-io: TCP, TLS и кадры RFC 6455. */
object Fs2GatewaySocket:

  private val BlankLine = ByteVector("\r\n\r\n".getBytes)
  private val MaxRead   = 8192

  /**
   * Открывает соединение и делает рукопожатие. Закрывает соединение кодом 1000 при освобождении.
   */
  def open[F[_]: Async](uri: Uri): Resource[F, GatewaySocket[F]] =
    val network = Network.forAsync[F]
    for
      target <- Resource.eval(
        Async[F].fromOption(endpoint(uri), WebSocketError.InvalidUrl(uri.renderString))
      )
      random <- Resource.eval(Random.scalaUtilRandom[F])
      tcp    <- network.connect(target.address)
      socket <-
        if target.secure then tlsSocket(network, tcp, target.host)
        else Resource.pure[F, Socket[F]](tcp)
      key  <- Resource.eval(newKey(random))
      _    <- Resource.eval(sendRequest(socket, uri, key))
      rest <- Resource.eval(awaitAccept(socket, key))
      lock <- Resource.eval(Mutex[F])
      write = (opcode: Int, payload: ByteVector) =>
        writeFrame(socket, random, lock, opcode, payload)
      _ <- Resource.onFinalize(
        write(WebSocketCodec.Close, ByteVector.fromShort(1000.toShort)).handleError(_ => ())
      )
    yield session(socket, write, rest)

  /**
   * TLS с SNI: Discord отдаёт сертификат по имени хоста. `SNIHostName` — единственный тип из JDK,
   * который fs2 принимает в параметрах, поэтому он создаётся здесь и нигде больше.
   */
  private def tlsSocket[F[_]](
      network: Network[F],
      tcp: Socket[F],
      host: Host
  ): Resource[F, Socket[F]] =
    val params = TLSParameters(serverNames = Some(List(new SNIHostName(host.toString))))
    for
      tls    <- Resource.eval(network.tlsContext.system)
      socket <- tls.clientBuilder(tcp).withParameters(params).build
    yield socket

  /** Адрес, TLS и флаг wss. Дефолтный порт зависит от схемы. */
  private def endpoint(uri: Uri): Option[Target] =
    for
      host <- uri.host.flatMap(h => Host.fromString(h.value))
      secure = uri.scheme.exists(s => s.value === "wss" || s.value === "https")
      port <- Port.fromInt(uri.port.getOrElse(if secure then 443 else 80))
    yield Target(SocketAddress(host, port), host, secure)

  final private case class Target(address: SocketAddress[Host], host: Host, secure: Boolean)

  private def session[F[_]: MonadCancelThrow](
      socket: Socket[F],
      write: (Int, ByteVector) => F[Unit],
      leftover: ByteVector
  ): GatewaySocket[F] =
    new GatewaySocket[F]:
      def send(text: String): F[Unit] =
        write(WebSocketCodec.Text, WebSocketCodec.utf8(text))

      def frames: Stream[F, GatewayFrame] =
        val bytes = Stream.chunk(Chunk.byteVector(leftover)) ++ socket.reads
        events(WebSocketCodec.frames(bytes), payload => write(WebSocketCodec.Pong, payload))

  private def newKey[F[_]: Functor](random: Random[F]): F[String] =
    random.nextBytes(16).map(bytes => ByteVector(bytes).toBase64)

  private def sendRequest[F[_]](socket: Socket[F], uri: Uri, key: String): F[Unit] =
    val host    = uri.host.map(_.value).getOrElse("")
    val request =
      s"GET ${uri.toOriginForm.renderString} HTTP/1.1\r\n" +
        s"Host: $host\r\n" +
        "Upgrade: websocket\r\n" +
        "Connection: Upgrade\r\n" +
        s"Sec-WebSocket-Key: $key\r\n" +
        "Sec-WebSocket-Version: 13\r\n\r\n"
    socket.write(Chunk.byteVector(WebSocketCodec.utf8(request)))

  /**
   * Читает ответ до пустой строки и проверяет статус и Sec-WebSocket-Accept. Возвращает байты, уже
   * пришедшие после заголовков: они относятся к первым кадрам.
   */
  private def awaitAccept[F[_]: MonadThrow](socket: Socket[F], key: String): F[ByteVector] =
    readHead(socket, ByteVector.empty).flatMap { case (head, leftover) =>
      verify(head, key).map(_ => leftover)
    }

  private def readHead[F[_]: MonadThrow](
      socket: Socket[F],
      acc: ByteVector
  ): F[(ByteVector, ByteVector)] =
    val end = acc.indexOfSlice(BlankLine)
    if end >= 0 then MonadThrow[F].pure((acc.take(end + 4), acc.drop(end + 4)))
    else
      socket.read(MaxRead).flatMap {
        case None => MonadThrow[F].raiseError(WebSocketError.HandshakeRejected("connection closed"))
        case Some(chunk) => readHead(socket, acc ++ ByteVector(chunk.toArray))
      }

  private def verify[F[_]: MonadThrow](head: ByteVector, key: String): F[Unit] =
    val lines  = head.decodeUtf8.getOrElse("").split("\r\n").toList
    val status = lines.headOption.getOrElse("")
    val accept = lines.collectFirst {
      case line if line.toLowerCase.startsWith("sec-websocket-accept:") =>
        line.drop("sec-websocket-accept:".length).trim
    }
    val expected = WebSocketCodec.acceptKey(key)
    if !status.startsWith("HTTP/1.1 101") then
      MonadThrow[F].raiseError(WebSocketError.HandshakeRejected(status))
    else if !accept.contains(expected) then
      MonadThrow[F].raiseError(WebSocketError.BadAccept(expected, accept))
    else MonadThrow[F].unit

  /** Маскированный кадр под замком: несколько fiber-ов могут писать одновременно. */
  private def writeFrame[F[_]: MonadCancelThrow](
      socket: Socket[F],
      random: Random[F],
      lock: Mutex[F],
      opcode: Int,
      payload: ByteVector
  ): F[Unit] =
    random.nextBytes(4).flatMap { key =>
      val frame = WebSocketCodec.encode(opcode, payload, ByteVector(key))
      lock.lock.use(_ => socket.write(Chunk.byteVector(frame)))
    }

  /** Серверные кадры в события клиента. Ping отвечаем Pong, Close завершает поток. */
  private def events[F[_]: MonadThrow](
      frames: Stream[F, WebSocketCodec.Frame],
      pong: ByteVector => F[Unit]
  ): Stream[F, GatewayFrame] =
    frames
      .takeThrough(_.opcode =!= WebSocketCodec.Close)
      .evalMap(frame => toEvent(frame, pong))
      .unNone

  private def toEvent[F[_]: MonadThrow](
      frame: WebSocketCodec.Frame,
      pong: ByteVector => F[Unit]
  ): F[Option[GatewayFrame]] =
    frame.opcode match
      case WebSocketCodec.Text =>
        frame.payload.decodeUtf8 match
          case Right(text) => MonadThrow[F].pure(Some(GatewayFrame.Text(text)))
          case Left(_)     => MonadThrow[F].raiseError(WebSocketError.InvalidText)
      case WebSocketCodec.Close =>
        MonadThrow[F].pure(Some(GatewayFrame.Closed(closeCode(frame.payload))))
      case WebSocketCodec.Ping =>
        pong(frame.payload).map(_ => None)
      case _ => MonadThrow[F].pure(None)

  /** Код закрытия — первые два байта, без них RFC даёт 1005. */
  private def closeCode(payload: ByteVector): Int =
    if payload.size >= 2 then payload.take(2).toLong(signed = false).toInt else 1005
