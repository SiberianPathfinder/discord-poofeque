package poofeque.discord.gateway

import cats.effect.{IO, Ref}
import com.comcast.ip4s.{host, port, SocketAddress}
import fs2.Chunk
import fs2.io.net.{Network, Socket}
import munit.CatsEffectSuite
import org.http4s.Uri
import scodec.bits.ByteVector

class Fs2GatewaySocketSuite extends CatsEffectSuite:

  /**
   * Минимальный сервер: отвечает на рукопожатие, принимает маскированный кадр клиента, шлёт свой.
   */
  private def serve(received: Ref[IO, Option[String]])(socket: Socket[IO]): IO[Unit] =
    for
      request <- socket
        .read(8192)
        .map(_.map(c => ByteVector(c.toArray)).getOrElse(ByteVector.empty))
      key = requestKey(request)
      _ <- socket.write(
        Chunk.byteVector(
          WebSocketCodec.utf8(
            "HTTP/1.1 101 Switching Protocols\r\n" +
              "Upgrade: websocket\r\n" +
              "Connection: Upgrade\r\n" +
              s"Sec-WebSocket-Accept: ${WebSocketCodec.acceptKey(key)}\r\n\r\n"
          )
        )
      )
      frame <- socket.read(8192).map(_.map(c => ByteVector(c.toArray)).getOrElse(ByteVector.empty))
      maskKey = frame.slice(2, 6)
      payload = WebSocketCodec.mask(frame.drop(6).take(frame(1) & 0x7f), maskKey)
      _ <- received.set(payload.decodeUtf8.toOption)
      _ <- socket.write(
        Chunk.byteVector(ByteVector(0x81, 0x0c) ++ WebSocketCodec.utf8("hello client"))
      )
    yield ()

  private def requestKey(request: ByteVector): String =
    request.decodeUtf8
      .getOrElse("")
      .split("\r\n")
      .collectFirst {
        case line if line.startsWith("Sec-WebSocket-Key: ") =>
          line.drop("Sec-WebSocket-Key: ".length)
      }
      .getOrElse("")

  test("exchanges text frames with a server over loopback") {
    Ref.of[IO, Option[String]](None).flatMap { received =>
      Network[IO].bind(SocketAddress(host"127.0.0.1", port"0")).use { server =>
        val address = server.address
        server.accept.take(1).evalMap(serve(received)).compile.drain.background.use { _ =>
          for
            uri <- IO.fromEither(
              Uri.fromString(s"ws://127.0.0.1:${address.asIpUnsafe.port.value}/?v=10&encoding=json")
            )
            frames <- Fs2GatewaySocket.open[IO](uri).use { gateway =>
              gateway.send("hello server") >> gateway.frames.take(1).compile.toList
            }
            sent <- received.get
          yield
            assertEquals(frames, List(GatewayFrame.Text("hello client")))
            assertEquals(sent, Some("hello server"))
        }
      }
    }
  }
