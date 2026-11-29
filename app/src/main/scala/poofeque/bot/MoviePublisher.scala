package poofeque.bot

import cats.MonadThrow
import cats.effect.std.Random
import cats.syntax.applicative.*
import cats.syntax.applicativeError.*
import cats.syntax.eq.*
import cats.syntax.flatMap.*
import cats.syntax.foldable.*
import cats.syntax.functor.*
import cats.syntax.traverse.*
import org.typelevel.log4cats.Logger
import poofeque.bot.discord.DiscordGateway
import poofeque.discord.ForumThread

/**
 * Сценарий `/movie`: выбирает фильм из постов форума с тегом, заменяет тег его треда и публикует
 * анонс киновочинга. Его вызывают и slash-команда, и HTTP-эндпоинт.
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

  private def draw(forumId: String, guildId: String, tagId: String): F[Option[MovieChance]] =
    for
      threads <- gateway.forumThreads(guildId, forumId)
      tagged = threads.filter(_.appliedTags.exists(_ === tagId))
      counted <- tagged.traverse(reactions).map(_.flatten)
      chances = MovieDraw.chances(counted)
      _     <- logChances(chances)
      point <- random.nextDouble
    yield MovieDraw.pick(chances, point)

  /** Число реакций поста. Пост, который не удалось прочитать, пропускается. */
  private def reactions(thread: ForumThread): F[Option[(ForumThread, Int)]] =
    gateway.messageReactions(thread.id, thread.id).attempt.flatMap {
      case Right(count) => Option(thread -> count).pure[F]
      case Left(error)  =>
        logger
          .warn(error)(s"movie: skipped thread ${thread.id} '${thread.name}'")
          .as(Option.empty[(ForumThread, Int)])
    }

  private def logChances(chances: List[MovieChance]): F[Unit] =
    logger.info(s"movie: ${chances.size} films") >>
      chances.traverse_ { c =>
        logger.info(
          s"movie: '${c.title}' (${c.threadId}) reactions=${c.reactions} chance=${c.percent}"
        )
      }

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
