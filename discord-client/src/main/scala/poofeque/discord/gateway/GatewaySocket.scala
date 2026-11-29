package poofeque.discord.gateway

import fs2.Stream

/** Кадр от Gateway: текст или закрытие соединения с кодом. */
enum GatewayFrame:
  case Text(payload: String)
  case Closed(code: Int)

/**
 * Транспорт Gateway: отправка текстовых кадров и входящий поток. Граница нужна, чтобы протокольная
 * логика тестировалась без сети.
 */
trait GatewaySocket[F[_]]:
  def send(text: String): F[Unit]
  def frames: Stream[F, GatewayFrame]
