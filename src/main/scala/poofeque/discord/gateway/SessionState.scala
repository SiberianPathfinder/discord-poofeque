package poofeque.discord.gateway

import org.http4s.Uri

/**
 * Состояние сессии Gateway, нужное для Resume: id сессии, адрес переподключения и последний `s`.
 */
final case class SessionState(
    sessionId: Option[String],
    resumeUrl: Option[Uri],
    seq: Option[Long]
)

object SessionState:
  val empty: SessionState = SessionState(None, None, None)
