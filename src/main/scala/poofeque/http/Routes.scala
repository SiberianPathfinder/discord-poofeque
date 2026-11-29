package poofeque.http

import cats.effect.IO
import io.circe.Json
import io.circe.syntax.*
import org.http4s.circe.CirceEntityCodec.*
import org.http4s.dsl.io.*
import org.http4s.implicits.*
import org.http4s.{HttpApp, HttpRoutes, Request, Response}
import org.typelevel.log4cats.Logger
import poofeque.bot.{
  MovieChance,
  MovieConfig,
  MovieInput,
  MovieInputError,
  MovieOutcome,
  MoviePublisher
}

/**
 * HTTP-эндпоинты. `GET /health` для Docker. `POST /cinemawatching` запускает `/movie` без Discord:
 * тело запроса — опции команды, например `{"tag": "123", "channel": "456"}`. Сервер берётся из
 * конфига бота.
 */
object Routes:

  def httpApp(
      publisher: MoviePublisher[IO],
      guildId: String,
      config: MovieConfig,
      logger: Logger[IO]
  ): HttpApp[IO] =
    HttpRoutes
      .of[IO] {
        case GET -> Root / "health"                    => Ok("ok")
        case request @ POST -> Root / "cinemawatching" =>
          cinemawatching(request, publisher, guildId, config, logger)
      }
      .orNotFound

  private def cinemawatching(
      request: Request[IO],
      publisher: MoviePublisher[IO],
      guildId: String,
      config: MovieConfig,
      logger: Logger[IO]
  ): IO[Response[IO]] =
    request.attemptAs[Map[String, String]].value.flatMap {
      case Left(failure)  => BadRequest(error(failure.message))
      case Right(options) =>
        MovieInput.fromOptions(guildId, config, options) match
          case Left(MovieInputError.MissingTag) => BadRequest(error("option tag is required"))
          case Right(input)                     =>
            publisher
              .publish(input)
              .flatMap {
                case MovieOutcome.RetagFailed(movie) => BadGateway(json("retag_failed", movie))
                case outcome                         => Ok(outcomeJson(outcome))
              }
              .handleErrorWith { e =>
                logger.error(e)("cinemawatching failed") >>
                  InternalServerError(error("internal error"))
              }
    }

  private def outcomeJson(outcome: MovieOutcome): Json = outcome match
    case MovieOutcome.NoFilms            => Json.obj("result" -> "no_films".asJson)
    case MovieOutcome.Published(movie)   => json("published", movie)
    case MovieOutcome.RetagFailed(movie) => json("retag_failed", movie)

  private def json(result: String, movie: MovieChance): Json =
    Json.obj(
      "result"   -> result.asJson,
      "threadId" -> movie.threadId.asJson,
      "title"    -> movie.title.asJson,
      "chance"   -> movie.percent.asJson
    )

  private def error(message: String): Json = Json.obj("error" -> message.asJson)
