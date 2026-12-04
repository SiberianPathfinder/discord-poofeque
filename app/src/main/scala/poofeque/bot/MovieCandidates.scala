package poofeque.bot

import cats.Monad
import cats.syntax.flatMap.*
import cats.syntax.foldable.*
import cats.syntax.functor.*
import org.typelevel.log4cats.Logger

/**
 * Кандидаты розыгрыша: фильмы под тегом и их шансы по стратегии `authors` с `decay`
 * [[MovieDraw.Decay]]. Фильмы берутся из [[MovieStore]], то есть на момент последней синхронизации
 * форума, счётчики авторов восстанавливаются из истории киновочингов под всеми тегами. Ничего не
 * меняют, поэтому годятся и для розыгрыша, и для предпросмотра.
 */
final class MovieCandidates[F[_]: Monad](store: MovieStore[F], logger: Logger[F]):

  def chances(tagId: String): F[List[MovieChance]] =
    for
      posts    <- store.tagged(tagId)
      counters <- store.authorPicks.map(AuthorCounters.replay)
      chances = MovieDraw.authorChances(posts, counters, MovieDraw.Decay)
      _ <- log(counters, chances)
    yield chances

  private def log(counters: AuthorCounters, chances: List[MovieChance]): F[Unit] =
    val picks = counters.picks.toList.sorted.map((author, m) => s"$author=$m").mkString(", ")
    logger.info(
      s"movie: ${chances.size} films, round ${counters.round}, " +
        s"picks [$picks], last ${counters.last.getOrElse("none")}"
    ) >>
      chances.traverse_ { c =>
        logger.info(
          s"movie: '${c.title}' (${c.threadId}) author=${c.authorName} " +
            s"reactions=${c.reactions} chance=${c.percent}"
        )
      }
