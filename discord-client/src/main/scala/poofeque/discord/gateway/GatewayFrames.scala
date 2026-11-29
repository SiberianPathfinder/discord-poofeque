package poofeque.discord.gateway

import io.circe.Json

/** Исходящие кадры Gateway. Возвращают готовую JSON-строку. */
object GatewayFrames:

  private val client = "poofeque"

  def identify(token: String, intents: Int): String =
    frame(
      GatewayOp.Identify,
      Json.obj(
        "token"      -> Json.fromString(token),
        "intents"    -> Json.fromInt(intents),
        "properties" -> Json.obj(
          "os"      -> Json.fromString("linux"),
          "browser" -> Json.fromString(client),
          "device"  -> Json.fromString(client)
        )
      )
    )

  def resume(token: String, sessionId: String, seq: Option[Long]): String =
    frame(
      GatewayOp.Resume,
      Json.obj(
        "token"      -> Json.fromString(token),
        "session_id" -> Json.fromString(sessionId),
        "seq"        -> seqJson(seq)
      )
    )

  def heartbeat(seq: Option[Long]): String =
    frame(GatewayOp.Heartbeat, seqJson(seq))

  private def seqJson(seq: Option[Long]): Json =
    seq.fold(Json.Null)(Json.fromLong)

  private def frame(op: Int, d: Json): String =
    Json.obj("op" -> Json.fromInt(op), "d" -> d).noSpaces
