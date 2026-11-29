package poofeque.discord.gateway

import cats.syntax.eq.*
import fs2.{Pull, RaiseThrowable, Stream}
import scodec.bits.ByteVector

/**
 * Кодек кадров WebSocket (RFC 6455) для клиента. Фрагментация не поддерживается: Discord отправляет
 * каждое сообщение одним кадром, иначе возвращается [[WebSocketError.Fragmented]].
 */
private[gateway] object WebSocketCodec:

  val Text: Int  = 0x1
  val Close: Int = 0x8
  val Ping: Int  = 0x9
  val Pong: Int  = 0xa

  /** Кадр от сервера: код операции и полезная нагрузка. */
  final case class Frame(opcode: Int, payload: ByteVector)

  private val Fin    = 0x80
  private val Masked = 0x80

  /** GUID из RFC 6455 для вычисления Sec-WebSocket-Accept. */
  private val AcceptGuid = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"

  /** Строки здесь ASCII или проверенный UTF-8, ошибка кодирования невозможна. */
  def utf8(s: String): ByteVector =
    ByteVector.encodeUtf8(s).getOrElse(ByteVector.empty)

  /** Sec-WebSocket-Accept для ключа из запроса. */
  def acceptKey(clientKey: String): String =
    utf8(clientKey + AcceptGuid).sha1.toBase64

  /** Кадр клиента: маскированный, с 4-байтным ключом маски. */
  def encode(opcode: Int, payload: ByteVector, maskKey: ByteVector): ByteVector =
    val length = payload.size
    val size   =
      if length < 126 then ByteVector((Masked | length).toByte)
      else if length <= 0xffff then
        ByteVector((Masked | 126).toByte) ++ ByteVector.fromShort(length.toShort)
      else ByteVector((Masked | 127).toByte) ++ ByteVector.fromLong(length.toLong)
    ByteVector((Fin | opcode).toByte) ++ size ++ maskKey ++ mask(payload, maskKey)

  /** XOR с ключом по кругу. Обратимо: повторное применение возвращает исходные байты. */
  def mask(payload: ByteVector, key: ByteVector): ByteVector =
    ByteVector(payload.toArray.zipWithIndex.map((b, i) => (b ^ key(i % 4)).toByte))

  /** Разбирает байты сервера в кадры. Серверные кадры не маскированы. */
  def frames[F[_]: RaiseThrowable](bytes: Stream[F, Byte]): Stream[F, Frame] =
    readFrames(bytes).stream

  private def readFrames[F[_]: RaiseThrowable](bytes: Stream[F, Byte]): Pull[F, Frame, Unit] =
    withBytes(bytes, 2) { (head, rest) =>
      val fin     = (head(0) & Fin) =!= 0
      val opcode  = head(0) & 0x0f
      val code    = head(1) & 0x7f
      val extSize = code match
        case 126 => 2
        case 127 => 8
        case _   => 0
      withBytes(rest, extSize) { (ext, afterExt) =>
        val length = if extSize === 0 then code.toLong else ext.toLong(signed = false)
        withBytes(afterExt, length.toInt) { (payload, after) =>
          if !fin || opcode === 0 then Pull.raiseError[F](WebSocketError.Fragmented)
          else Pull.output1(Frame(opcode, payload)) >> readFrames(after)
        }
      }
    }

  private def withBytes[F[_], A](bytes: Stream[F, Byte], n: Int)(
      k: (ByteVector, Stream[F, Byte]) => Pull[F, Frame, Unit]
  ): Pull[F, Frame, Unit] =
    exactly(bytes, n).flatMap {
      case None                => Pull.done
      case Some((chunk, rest)) => k(chunk, rest)
    }

  /** Ровно `n` байт или `None`, если поток кончился раньше. */
  private def exactly[F[_]](
      bytes: Stream[F, Byte],
      n: Int
  ): Pull[F, Nothing, Option[(ByteVector, Stream[F, Byte])]] =
    if n === 0 then Pull.pure(Some((ByteVector.empty, bytes)))
    else
      bytes.pull
        .unconsN(n, allowFewer = false)
        .map(_.map((chunk, rest) => (ByteVector(chunk.toArray), rest)))
