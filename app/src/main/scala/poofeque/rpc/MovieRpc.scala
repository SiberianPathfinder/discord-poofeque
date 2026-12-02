package poofeque.rpc

import cats.MonadThrow
import cats.syntax.applicative.*
import cats.syntax.applicativeError.*
import cats.syntax.flatMap.*
import cats.syntax.functor.*
import connectrpc.Code
import me.ivovk.connect_rpc_scala.ConnectException
import poofeque.bot.{
  MovieCandidates,
  MovieChance,
  MovieConfig,
  MovieInput,
  MovieInputError,
  MovieOutcome,
  MoviePublisher
}
import poofeque.v1.movie.{
  DrawRequest,
  DrawResponse,
  Movie,
  MovieServiceConnect,
  PreviewRequest,
  PreviewResponse
}

/** `MovieService` поверх тех же сценариев, что и `/movie`. Сервер берётся из конфига. */
final class MovieRpc[F[_]: MonadThrow](
    publisher: MoviePublisher[F],
    candidates: MovieCandidates[F],
    guildId: String,
    config: MovieConfig
) extends MovieServiceConnect.SimpleService[F]:

  def draw(request: DrawRequest): F[DrawResponse] =
    val options = Map(MovieInput.Tag -> request.tagId) ++
      request.channelId.map(MovieInput.Channel -> _) ++
      request.replacementTagId.map(MovieInput.ReplacementTag -> _)
    input(options).flatMap(publisher.publish).map {
      case MovieOutcome.NoFilms          => DrawResponse().withNoFilms(DrawResponse.NoFilms())
      case MovieOutcome.Published(movie) =>
        DrawResponse().withPublished(DrawResponse.Published(Some(MovieRpc.movie(movie))))
      case MovieOutcome.RetagFailed(movie) =>
        DrawResponse().withRetagFailed(DrawResponse.RetagFailed(Some(MovieRpc.movie(movie))))
    }

  def preview(request: PreviewRequest): F[PreviewResponse] =
    input(Map(MovieInput.Tag -> request.tagId))
      .flatMap(i => candidates.chances(i.tagId))
      .map(chances => PreviewResponse(chances.map(MovieRpc.movie)))

  private def input(options: Map[String, String]): F[MovieInput] =
    MovieInput.fromOptions(guildId, config, options) match
      case Right(input)                     => input.pure
      case Left(MovieInputError.MissingTag) =>
        ConnectException(Code.InvalidArgument, "tag_id is required").raiseError

object MovieRpc:

  def movie(chance: MovieChance): Movie =
    Movie(
      chance.threadId,
      chance.title,
      chance.reactions,
      chance.chance,
      chance.authorId,
      chance.authorName
    )
