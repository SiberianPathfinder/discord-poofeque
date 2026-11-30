package poofeque.discord.rest

import cats.effect.{IO, Resource}
import fs2.{Chunk, Stream}
import fs2.compression.Compression
import munit.CatsEffectSuite
import org.http4s.client.Client
import org.http4s.headers.`Content-Encoding`
import org.http4s.{ContentCoding, Headers, Method, Request, Response, Status, Uri}
import org.typelevel.log4cats.LoggerFactory
import org.typelevel.log4cats.slf4j.Slf4jFactory
import scodec.bits.ByteVector

class DiscordRestLogSuite extends CatsEffectSuite:

  private given LoggerFactory[IO] = Slf4jFactory.create[IO]

  private val body = """{"name":"ping","type":1}"""

  /** Сервер-эхо: возвращает тело запроса как тело ответа. */
  private val echo = Client[IO] { request =>
    Resource
      .eval(request.bodyText.compile.string)
      .map(text => Response[IO](Status.Ok).withEntity(text))
  }

  test("passes the request and response bodies through unchanged") {
    val request = Request[IO](Method.PUT, Uri.unsafeFromString("https://discord.com/api/v10/x"))
      .withEntity(body)
    DiscordRestLog[IO](echo).flatMap(
      _.run(request).use(_.bodyText.compile.string).map(assertEquals(_, body))
    )
  }

  test("hands the caller a decoded body when the server sends gzip") {
    val gzipped = Stream
      .chunk(Chunk.array(body.getBytes("UTF-8")))
      .through(Compression[IO].gzip())
      .compile
      .toList
      .map(bytes => ByteVector(bytes.toArray))
    val server = Client[IO] { _ =>
      Resource.eval(gzipped).map { bytes =>
        Response[IO](Status.Ok, headers = Headers(`Content-Encoding`(ContentCoding.gzip)))
          .withBodyStream(Stream.chunk(Chunk.byteVector(bytes)))
      }
    }
    val request = Request[IO](Method.GET, Uri.unsafeFromString("https://discord.com/api/v10/x"))
    DiscordRestLog[IO](server).flatMap(
      _.run(request)
        .use { response =>
          val encodingRemoved = response.headers.get[`Content-Encoding`].isEmpty
          response.bodyText.compile.string.map(text => (encodingRemoved, text))
        }
        .map { case (encodingRemoved, text) =>
          assert(encodingRemoved)
          assertEquals(text, body)
        }
    )
  }

  test("masks interaction tokens in callback and webhook paths") {
    val log =
      "HTTP/1.1 POST https://discord.com/api/v10/interactions/77/aW50ZXJh.Y3Rpb24/callback " +
        "PATCH https://discord.com/api/v10/webhooks/42/aW50ZXJh.Y3Rpb24/messages/@original"
    assertEquals(
      DiscordRestLog.redact(log),
      "HTTP/1.1 POST https://discord.com/api/v10/interactions/77/<redacted>/callback " +
        "PATCH https://discord.com/api/v10/webhooks/42/<redacted>/messages/@original"
    )
  }

  test("leaves other paths as they are") {
    val log = "GET https://discord.com/api/v10/channels/42/messages/43"
    assertEquals(DiscordRestLog.redact(log), log)
  }
