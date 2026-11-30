package poofeque.discord.rest

import cats.effect.Async
import cats.syntax.functor.*
import fs2.compression.Compression
import org.http4s.client.Client
import org.http4s.client.middleware.{GZip, Logger as HttpLogger}
import org.typelevel.log4cats.LoggerFactory
import scala.util.matching.Regex

/**
 * Логирование REST-вызовов Discord встроенным middleware http4s: запрос и ответ с заголовками и
 * телом. Заголовок `Authorization` маскируется, токен бота в логи не попадает. Токены
 * interaction'ов из путей `/interactions/{id}/{token}` и `/webhooks/{app}/{token}` тоже
 * маскируются: 15 минут после команды по ним можно отвечать от имени бота.
 *
 * Ответ распаковывается до логгера (`GZip` внутри): иначе в логе сжатые байты. Заголовок
 * `Content-Encoding` при этом снимается, и sttp не распаковывает тело второй раз.
 */
object DiscordRestLog:

  def apply[F[_]: Async: Compression](
      underlying: Client[F]
  )(using loggers: LoggerFactory[F]): F[Client[F]] =
    loggers.create.map { logger =>
      HttpLogger[F](
        logHeaders = true,
        logBody = true,
        logAction = Some(text => logger.info(s"Discord REST: ${redact(text)}"))
      )(GZip[F]()(underlying))
    }

  private val TokenInPath: Regex = "(/(?:interactions|webhooks)/\\d+/)[^/\\s?]+".r

  private[rest] def redact(text: String): String = TokenInPath.replaceAllIn(text, "$1<redacted>")
