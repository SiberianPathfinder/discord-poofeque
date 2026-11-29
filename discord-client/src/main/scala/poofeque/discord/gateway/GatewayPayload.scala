package poofeque.discord.gateway

import io.circe.{Decoder, Json}
import io.circe.generic.semiauto.deriveDecoder

/** Входящий кадр Gateway: код операции, данные, номер последовательности и имя события. */
final case class GatewayPayload(op: Int, d: Option[Json], s: Option[Long], t: Option[String])

object GatewayPayload:
  given Decoder[GatewayPayload] = deriveDecoder

/** Коды операций Gateway, которые использует бот. */
object GatewayOp:
  val Dispatch: Int       = 0
  val Heartbeat: Int      = 1
  val Identify: Int       = 2
  val Resume: Int         = 6
  val Reconnect: Int      = 7
  val InvalidSession: Int = 9
  val Hello: Int          = 10
  val HeartbeatAck: Int   = 11

  /** Имя операции для логов: `HEARTBEAT_ACK` вместо `11`. Неизвестный код выводится как есть. */
  def name(op: Int): String = op match
    case Dispatch       => "DISPATCH"
    case Heartbeat      => "HEARTBEAT"
    case Identify       => "IDENTIFY"
    case Resume         => "RESUME"
    case Reconnect      => "RECONNECT"
    case InvalidSession => "INVALID_SESSION"
    case Hello          => "HELLO"
    case HeartbeatAck   => "HEARTBEAT_ACK"
    case other          => s"UNKNOWN($other)"

/** Битовая маска intents. Для slash-команд достаточно `GUILDS`, привилегированные не нужны. */
object GatewayIntents:
  val Guilds: Int = 1 << 0
