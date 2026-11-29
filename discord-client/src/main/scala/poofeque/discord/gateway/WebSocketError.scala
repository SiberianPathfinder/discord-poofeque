package poofeque.discord.gateway

/**
 * Ошибки WebSocket-транспорта. Наследуют `Exception`, чтобы попадать в error-канал `F` без `throw`.
 */
enum WebSocketError extends Exception:
  case InvalidUrl(url: String)
  case HandshakeRejected(statusLine: String)
  case BadAccept(expected: String, actual: Option[String])
  case Fragmented
  case InvalidText
