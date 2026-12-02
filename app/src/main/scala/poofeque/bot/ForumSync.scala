package poofeque.bot

import cats.Monad
import cats.syntax.flatMap.*
import cats.syntax.functor.*
import cats.syntax.traverse.*
import org.typelevel.log4cats.Logger
import poofeque.bot.discord.DiscordGateway
import poofeque.discord.ForumThread

/** Итог синхронизации: фильмов на форуме и постов, которые пропали с прошлой синхронизации. */
final case class ForumSyncReport(movies: Int, removed: Int)

/**
 * Полная синхронизация форума с фильмами: читает все треды, реакции на их первые сообщения и
 * username авторов (один запрос на автора) и сохраняет снимок в [[MovieStore]]. Запускается на
 * старте бота и через `AdminService.SyncForum`.
 */
final class ForumSync[F[_]: Monad](
    gateway: DiscordGateway[F],
    store: MovieStore[F],
    logger: Logger[F],
    guildId: String,
    forumId: String
):

  def run: F[ForumSyncReport] =
    for
      threads <- gateway.forumThreads(guildId, forumId)
      posts   <- threads.groupBy(_.ownerId).toList.flatTraverse { (authorId, own) =>
        gateway.username(authorId).flatMap(name => own.traverse(post(name, _)).map(_.flatten))
      }
      removed <- store.sync(posts)
      report = ForumSyncReport(posts.size, removed)
      _ <- logger.info(s"forum sync: ${report.movies} films, ${report.removed} removed")
    yield report

  /** Пост с реакциями. Тред без первого сообщения фильмом не считается. */
  private def post(authorName: String, thread: ForumThread): F[Option[MoviePost]] =
    gateway.messageReactions(thread.id, thread.id).flatMap {
      case Some(reactions) =>
        Monad[F].pure(
          Some(
            MoviePost(
              thread.id,
              thread.name,
              thread.ownerId,
              authorName,
              thread.appliedTags,
              reactions
            )
          )
        )
      case None =>
        logger
          .warn(s"forum sync: skipped thread ${thread.id} '${thread.name}' without a first message")
          .as(None)
    }
