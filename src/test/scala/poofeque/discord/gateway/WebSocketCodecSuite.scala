package poofeque.discord.gateway

import cats.effect.IO
import fs2.{Chunk, Stream}
import munit.CatsEffectSuite
import scodec.bits.ByteVector

class WebSocketCodecSuite extends CatsEffectSuite:

  private val key = ByteVector(1, 2, 3, 4)

  test("accept key matches the RFC 6455 example") {
    assertEquals(
      WebSocketCodec.acceptKey("dGhlIHNhbXBsZSBub25jZQ=="),
      "s3pPLMBiTxaQ9kYGzzhZRbK+xOo="
    )
  }

  test("masking is its own inverse") {
    val payload = WebSocketCodec.utf8("pong 🚀")
    assertEquals(WebSocketCodec.mask(WebSocketCodec.mask(payload, key), key), payload)
  }

  test("a short client frame is masked and carries the key") {
    val frame = WebSocketCodec.encode(WebSocketCodec.Text, WebSocketCodec.utf8("hi"), key)
    assertEquals(frame.take(2), ByteVector(0x81, 0x82))
    assertEquals(frame.slice(2, 6), key)
    assertEquals(WebSocketCodec.mask(frame.drop(6), key), WebSocketCodec.utf8("hi"))
  }

  test("a 16-bit length is used from 126 bytes") {
    val payload = ByteVector.fill(200)(7)
    val frame   = WebSocketCodec.encode(WebSocketCodec.Text, payload, key)
    assertEquals(frame.take(4), ByteVector(0x81, 0xfe, 0x00, 0xc8))
    assertEquals(frame.size, 4L + 4 + 200)
  }

  test("parses unmasked server frames with short and 16-bit lengths") {
    val short    = ByteVector(0x81, 0x02) ++ WebSocketCodec.utf8("hi")
    val payload  = ByteVector.fill(200)(65)
    val extended = ByteVector(0x81, 0x7e, 0x00, 0xc8) ++ payload
    val bytes    = Stream.chunk(Chunk.byteVector(short ++ extended))
    WebSocketCodec.frames[IO](bytes).compile.toList.map { frames =>
      assertEquals(frames.map(_.payload), List(WebSocketCodec.utf8("hi"), payload))
    }
  }

  test("a fragmented frame is a typed error") {
    val fragment = ByteVector(0x01, 0x02) ++ WebSocketCodec.utf8("hi")
    WebSocketCodec
      .frames[IO](Stream.chunk(Chunk.byteVector(fragment)))
      .compile
      .toList
      .attempt
      .map(result => assertEquals(result.left.toOption, Some(WebSocketError.Fragmented)))
  }
