package poofeque.bot

import cats.Monad
import cats.syntax.flatMap.*
import cats.syntax.foldable.*
import cats.syntax.functor.*
import org.typelevel.log4cats.Logger

/**
 * Кандидаты розыгрыша: фильмы под тегом и их шансы по числу реакций. Берутся из [[MovieStore]], то
 * есть на момент последней синхронизации форума. Ничего не меняют, поэтому годятся и для розыгрыша,
 * и для предпросмотра.
 */
final class MovieCandidates[F[_]: Monad](store: MovieStore[F], logger: Logger[F]):

  def chances(tagId: String): F[List[MovieChance]] =
    store.tagged(tagId).map(MovieDraw.chances).flatTap(logChances)

  private def logChances(chances: List[MovieChance]): F[Unit] =
    logger.info(s"movie: ${chances.size} films") >>
      chances.traverse_ { c =>
        logger.info(
          s"movie: '${c.title}' (${c.threadId}) reactions=${c.reactions} chance=${c.percent}"
        )
      }
