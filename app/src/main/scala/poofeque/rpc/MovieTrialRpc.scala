package poofeque.rpc

import cats.MonadThrow
import cats.effect.Ref
import cats.effect.std.Random
import cats.syntax.applicative.*
import cats.syntax.applicativeError.*
import cats.syntax.flatMap.*
import cats.syntax.functor.*
import connectrpc.Code
import me.ivovk.connect_rpc_scala.ConnectException
import poofeque.bot.{AuthorChance, MovieStore, MovieTrial, TrialState, TrialStrategy}
import poofeque.v1.movie_trial.{
  Author,
  LoadRequest,
  LoadResponse,
  MovieTrialServiceConnect,
  PickRequest,
  PickResponse,
  VoidRequest,
  VoidResponse
}

/**
 * `MovieTrialService`: тестовый прогон киновочинга. Состояние живёт в `state`, шаг прогона — чистый
 * [[MovieTrial.pick]]. Discord и история в БД не трогаются.
 */
final class MovieTrialRpc[F[_]: MonadThrow](
    store: MovieStore[F],
    state: Ref[F, TrialState],
    random: Random[F]
) extends MovieTrialServiceConnect.SimpleService[F]:

  def load(request: LoadRequest): F[LoadResponse] =
    val tag = request.tagId.trim
    if tag.isEmpty then invalid("tag_id is required")
    else
      strategy(request.strategy).flatMap { strategy =>
        store.tagged(tag).map(TrialState.loaded(strategy, _)).flatTap(state.set).map { loaded =>
          val chances = MovieTrial.chances(loaded)
          LoadResponse(
            chances.map(MovieRpc.movie),
            MovieTrial.authors(loaded, chances).map(MovieTrialRpc.author)
          )
        }
      }

  def pick(request: PickRequest): F[PickResponse] =
    random.nextDouble
      .flatMap(point => state.modify(MovieTrial.pick(point).run(_).value))
      .map { picked =>
        PickResponse(
          picked.movie.map(MovieRpc.movie),
          picked.candidates.map(MovieRpc.movie),
          picked.authors.map(MovieTrialRpc.author),
          picked.round
        )
      }

  def void(request: VoidRequest): F[VoidResponse] =
    state.set(TrialState.empty).as(VoidResponse())

  private def strategy(requested: LoadRequest.Strategy): F[TrialStrategy] = requested match
    case LoadRequest.Strategy.Authors(authors) =>
      val decay = authors.decay.getOrElse(MovieTrialRpc.DefaultDecay)
      // NaN не проходит ни одно сравнение
      if decay >= 0 && decay <= 1 then TrialStrategy.Authors(decay).pure
      else invalid("decay must be between 0 and 1")
    case _ => TrialStrategy.Simple.pure

  private def invalid[A](message: String): F[A] =
    ConnectException(Code.InvalidArgument, message).raiseError

object MovieTrialRpc:

  /** `decay` стратегии `authors`, если запрос его не задал. */
  val DefaultDecay: Double = 0.5

  /** Пустой прогон. */
  def create[F[_]: MonadThrow: Ref.Make](
      store: MovieStore[F],
      random: Random[F]
  ): F[MovieTrialRpc[F]] =
    Ref.of[F, TrialState](TrialState.empty).map(MovieTrialRpc[F](store, _, random))

  def author(chance: AuthorChance): Author =
    Author(chance.authorId, chance.authorName, chance.picks, chance.chance)
