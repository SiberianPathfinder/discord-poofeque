package poofeque.http

import cats.effect.{IO, Resource}
import me.ivovk.connect_rpc_scala.http4s.ConnectHttp4sRouteBuilder
import me.ivovk.connect_rpc_scala.interceptors.ErrorLoggingInterceptor
import org.http4s.dsl.io.*
import org.http4s.{HttpApp, HttpRoutes}
import org.typelevel.log4cats.Logger
import poofeque.v1.admin.AdminServiceConnect
import poofeque.v1.movie.MovieServiceConnect
import poofeque.v1.movie_trial.MovieTrialServiceConnect

/**
 * HTTP-сервер бота. `GET /health` для Docker, остальное — Connect-сервисы из `api`: `POST
 * /poofeque.v1.MovieService/Draw` и т.д. с телом JSON или protobuf.
 */
object Routes:

  def httpApp(
      movie: MovieServiceConnect.SimpleService[IO],
      trial: MovieTrialServiceConnect.SimpleService[IO],
      admin: AdminServiceConnect.SimpleService[IO],
      logger: Logger[IO]
  ): Resource[IO, HttpApp[IO]] =
    // Логируются ошибки с кодами 5xx: упавший Discord, баги. Ошибки клиента — нет.
    val errors = ErrorLoggingInterceptor
      .builder[IO]
      .withLogger((message, cause) => logger.error(cause)(message))
      .build()
    ConnectHttp4sRouteBuilder
      .forServices(
        MovieServiceConnect.bind(movie, errors),
        MovieTrialServiceConnect.bind(trial, errors),
        AdminServiceConnect.bind(admin, errors)
      )
      .withAdditionalRoutes(health)
      .build

  private val health: HttpRoutes[IO] = HttpRoutes.of[IO] { case GET -> Root / "health" =>
    Ok("ok")
  }
