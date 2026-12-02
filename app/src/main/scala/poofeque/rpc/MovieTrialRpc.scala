package poofeque.rpc

import cats.MonadThrow
import cats.effect.Ref
import cats.effect.std.Random
import cats.syntax.applicativeError.*
import cats.syntax.flatMap.*
import cats.syntax.functor.*
import connectrpc.Code
import me.ivovk.connect_rpc_scala.ConnectException
import poofeque.bot.{MovieDraw, MovieStore, MovieTrial}
import poofeque.v1.movie_trial.{
  LoadRequest,
  LoadResponse,
  MovieTrialServiceConnect,
  PickRequest,
  PickResponse,
  VoidRequest,
  VoidResponse
}

/**
 * `MovieTrialService`: тестовый прогон киновочинга. Пул живёт в `pool`, шаг прогона — чистый
 * [[MovieTrial.pick]]. Discord и история в БД не трогаются.
 */
final class MovieTrialRpc[F[_]: MonadThrow](
    store: MovieStore[F],
    pool: Ref[F, MovieTrial.Pool],
    random: Random[F]
) extends MovieTrialServiceConnect.SimpleService[F]:

  def load(request: LoadRequest): F[LoadResponse] =
    val tag = request.tagId.trim
    if tag.isEmpty then ConnectException(Code.InvalidArgument, "tag_id is required").raiseError
    else
      store.tagged(tag).flatTap(pool.set).map { posts =>
        LoadResponse(MovieDraw.chances(posts).map(MovieRpc.movie))
      }

  def pick(request: PickRequest): F[PickResponse] =
    random.nextDouble
      .flatMap(point => pool.modify(MovieTrial.pick(point).run(_).value))
      .map { picked =>
        PickResponse(picked.movie.map(MovieRpc.movie), picked.candidates.map(MovieRpc.movie))
      }

  def void(request: VoidRequest): F[VoidResponse] =
    pool.set(Nil).as(VoidResponse())

object MovieTrialRpc:

  /** Прогон с пустым пулом. */
  def create[F[_]: MonadThrow: Ref.Make](
      store: MovieStore[F],
      random: Random[F]
  ): F[MovieTrialRpc[F]] =
    Ref.of[F, MovieTrial.Pool](Nil).map(MovieTrialRpc[F](store, _, random))
