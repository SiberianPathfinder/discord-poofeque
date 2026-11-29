package poofeque.bot

import cats.MonadThrow
import cats.effect.std.Random
import cats.syntax.applicative.*
import cats.syntax.applicativeError.*
import cats.syntax.flatMap.*
import cats.syntax.functor.*
import org.typelevel.log4cats.Logger
import poofeque.bot.discord.DiscordGateway

/**
 * Сценарий `/movie`: выбирает фильм из постов форума с тегом, заменяет тег его треда и публикует
 * анонс киновочинга. Его вызывают и slash-команда, и `MovieService.Draw`.
 */
final class MoviePublisher[F[_]: MonadThrow](
    gateway: DiscordGateway[F],
    random: Random[F],
    logger: Logger[F],
    config: MovieConfig
):

  def publish(input: MovieInput): F[MovieOutcome] =
    draw(input.forumId, input.guildId, input.tagId).flatMap {
      case None        => MovieOutcome.NoFilms.pure[F]
      case Some(movie) =>
        gateway.setThreadTags(movie.threadId, List(input.replacementTagId)).attempt.flatMap {
          case Right(_) =>
            gateway
              .postMessage(
                input.channelId,
                MoviePublisher.announcement(config, input.guildId, movie.threadId)
              )
              .as(MovieOutcome.Published(movie))
          case Left(error) =>
            logger
              .error(error)(s"movie: cannot retag thread ${movie.threadId}")
              .as(MovieOutcome.RetagFailed(movie))
        }
    }

  private val candidates = MovieCandidates[F](gateway, logger)

  private def draw(forumId: String, guildId: String, tagId: String): F[Option[MovieChance]] =
    for
      chances <- candidates.chances(guildId, forumId, tagId)
      point   <- random.nextDouble
    yield MovieDraw.pick(chances, point)

object MoviePublisher:

  private val Blank = "⠀"

  /** Текст анонса. Пустые строки держатся на невидимом `Blank`, Discord схлопывает обычные. */
  def announcement(config: MovieConfig, guildId: String, threadId: String): String =
    val eventUrl = s"https://discord.com/events/$guildId/${config.eventId}"
    List(
      s"# Киновочинг ${config.emoji}",
      s"Просмотр фильма начался![$Blank]($eventUrl)",
      s"-# В голосовом канале планируем смотреть <#$threadId>",
      Blank,
      s"-# <@&${config.pingRoleId}>",
      Blank
    ).mkString("\n")
