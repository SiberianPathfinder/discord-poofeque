package poofeque.bot

import cats.MonadThrow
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
 * Кандидаты розыгрыша: посты форума с тегом и их шансы по числу реакций. Ничего не меняет в
 * Discord, поэтому годится и для розыгрыша, и для предпросмотра.
 */
final class MovieCandidates[F[_]: MonadThrow](gateway: DiscordGateway[F], logger: Logger[F]):

  def chances(guildId: String, forumId: String, tagId: String): F[List[MovieChance]] =
    for
      threads <- gateway.forumThreads(guildId, forumId)
      tagged = threads.filter(_.appliedTags.exists(_ === tagId))
      counted <- tagged.traverse(reactions).map(_.flatten)
      chances = MovieDraw.chances(counted)
      _ <- logChances(chances)
    yield chances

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
