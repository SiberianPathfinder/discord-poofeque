package poofeque.db

import cats.effect.{MonadCancelThrow, Resource}
import cats.syntax.applicative.*
import cats.syntax.apply.*
import cats.syntax.flatMap.*
import cats.syntax.functor.*
import poofeque.bot.{AuthorPick, Cinemawatching, MovieChance, MoviePost, MovieStore}
import skunk.{Codec, Command, Query, Session, Void}
import skunk.codec.all.{_text, float8, int4, int8, text}
import skunk.data.{Arr, Completion}
import skunk.implicits.*

/**
 * [[MovieStore]] в Postgres. Таблицы — в `db/migration`. У каждого запроса своя подпись
 * `db.query.summary`: по ней дашборд БД делит метрику `db.client.operation.duration`.
 */
final class SkunkMovieStore[F[_]: MonadCancelThrow](sessions: Resource[F, Session[F]])
    extends MovieStore[F]:

  import SkunkMovieStore.*

  /**
   * Синхронизированные строки получают `synced_at = now()`, то есть время начала транзакции.
   * Строки, которых в снимке не было, остаются со старым `synced_at` и помечаются удалёнными.
   */
  def sync(posts: List[MoviePost]): F[Int] =
    sessions.use { s =>
      s.transaction.surround {
        val upsert =
          if posts.isEmpty then ().pure[F] else s.execute(Upsert(posts.size))(posts).void
        upsert *> s.execute(MarkRemoved).map {
          case Completion.Update(count) => count
          case _                        => 0
        }
      }
    }

  def tagged(tagId: String): F[List[MoviePost]] =
    sessions.use(_.execute(Tagged)(tagId))

  def unwatched(watchedTagId: String): F[List[MoviePost]] =
    sessions.use(_.execute(Unwatched)(watchedTagId))

  def record(cinemawatching: Cinemawatching): F[Unit] =
    val movie      = cinemawatching.movie
    val candidates = cinemawatching.candidates
    val remaining  = cinemawatching.remainingAuthors.toList.sorted
    sessions.use { s =>
      s.transaction.surround {
        for
          id <- s.unique(InsertCinemawatching)((cinemawatching.tagId, movie.threadId, remaining))
          _  <- s.execute(InsertCandidates(candidates.size))(candidates.map(c => (id, c)))
          _  <- s.execute(Retag)((List(cinemawatching.replacementTagId), movie.threadId))
        yield ()
      }
    }

  def authorPicks: F[List[AuthorPick]] =
    sessions.use(_.execute(AuthorPicks))

object SkunkMovieStore:

  private val textList: Codec[List[String]] =
    _text.imap(_.flattenTo(List))(Arr.fromFoldable(_))

  private val post: Codec[MoviePost] =
    (text *: text *: text *: text *: textList *: int4).to[MoviePost]

  /** Пост, вернувшийся на форум, снова участвует в розыгрыше. */
  private def Upsert(n: Int): Command[List[MoviePost]] =
    sql"""insert into movies (thread_id, title, author_id, author_name, tag_ids, reactions)
          values ${post.values.list(n)}
          on conflict (thread_id) do update set
            title       = excluded.title,
            author_id   = excluded.author_id,
            author_name = excluded.author_name,
            tag_ids     = excluded.tag_ids,
            reactions   = excluded.reactions,
            synced_at   = now(),
            removed_at  = null""".command.withQuerySummary("upsert movies")

  private val MarkRemoved: Command[Void] =
    sql"""update movies set removed_at = now()
          where removed_at is null and synced_at < now()""".command
      .withQuerySummary("mark removed movies")

  private val Tagged: Query[String, MoviePost] =
    sql"""select thread_id, title, author_id, author_name, tag_ids, reactions from movies
          where removed_at is null and $text = any(tag_ids)"""
      .query(post)
      .withQuerySummary("select tagged movies")

  private val Unwatched: Query[String, MoviePost] =
    sql"""select thread_id, title, author_id, author_name, tag_ids, reactions from movies m
          where removed_at is null and not ($text = any(tag_ids))
            and not exists (select from cinemawatchings c where c.thread_id = m.thread_id)"""
      .query(post)
      .withQuerySummary("select unwatched movies")

  private val InsertCinemawatching: Query[(String, String, List[String]), Long] =
    sql"""insert into cinemawatchings (tag_id, thread_id, strategy, remaining_authors)
          values ($text, $text, 'authors', $textList)
          returning id""".query(int8).withQuerySummary("insert cinemawatchings")

  /** Название фильма не пишется: оно уже есть в `movies`. */
  private def InsertCandidates(n: Int): Command[List[(Long, MovieChance)]] =
    val row = (int8 *: text *: int4 *: float8).contramap[(Long, MovieChance)] { (id, c) =>
      (id, c.threadId, c.reactions, c.chance)
    }
    sql"""insert into cinemawatching_candidates (cinemawatching_id, thread_id, reactions, chance)
          values ${row.values.list(n)}""".command
      .withQuerySummary("insert cinemawatching_candidates")

  private val AuthorPicks: Query[Void, AuthorPick] =
    sql"""select m.author_id, c.remaining_authors
          from cinemawatchings c join movies m on m.thread_id = c.thread_id
          where c.strategy = 'authors'
          order by c.id"""
      .query(text *: textList)
      .map((author, remaining) => AuthorPick(author, remaining.toSet))
      .withQuerySummary("select author picks")

  private val Retag: Command[(List[String], String)] =
    sql"update movies set tag_ids = $textList where thread_id = $text".command
      .withQuerySummary("retag movie")
