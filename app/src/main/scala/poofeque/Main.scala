package poofeque

import cats.effect.std.Random
import cats.effect.{ExitCode, IO, IOApp}
import cats.syntax.apply.*
import com.comcast.ip4s.*
import org.http4s.HttpApp
import org.http4s.client.Client
import org.http4s.ember.client.EmberClientBuilder
import org.http4s.ember.server.EmberServerBuilder
import org.typelevel.log4cats.{Logger, LoggerFactory}
import org.typelevel.log4cats.slf4j.Slf4jFactory
import org.typelevel.otel4s.metrics.{Meter, MeterProvider}
import org.typelevel.otel4s.oteljava.OtelJava
import org.typelevel.otel4s.trace.TracerProvider
import poofeque.bot.{
  BotConfig,
  ForumSync,
  MovieCandidates,
  MovieInteraction,
  MoviePublisher,
  MovieStore,
  PingInteraction,
  PoofequeBot
}
import poofeque.bot.discord.LiveDiscordGateway
import poofeque.db.{Database, Migrations, SkunkMovieStore}
import poofeque.discord.gateway.{DiscordGatewayClient, Fs2GatewaySocket}
import poofeque.discord.rest.{
  DiscordEndpoints,
  DiscordRestClient,
  DiscordRestLog,
  DiscordRestMetrics
}
import poofeque.http.Routes
import poofeque.logging.{LogbackLogLevels, LogLevels}
import poofeque.rpc.{AdminRpc, MovieRpc, MovieTrialRpc}
import poofeque.telemetry.{RuntimeMetrics, Telemetry}
import scala.concurrent.duration.{DurationInt, FiniteDuration}
import sttp.client4.http4s.Http4sBackend
import sttp.model.Uri

/**
 * Точка входа. Мигрирует БД, поднимает HTTP-сервер для health check и эндпоинтов и бота, в фоне
 * синхронизирует форум с фильмами. Если бот завершился (фатальный код Gateway или ошибка) или БД
 * недоступна на старте, процесс завершается с ошибкой, и Docker перезапускает контейнер.
 */
object Main extends IOApp:

  private given LoggerFactory[IO] = Slf4jFactory.create[IO]

  private val ReconnectDelay: FiniteDuration = 5.seconds

  // SDK закрывается последним: в OTLP уходят и логи, и метрики остановки
  def run(args: List[String]): IO[ExitCode] =
    Telemetry.sdk[IO].use { sdk =>
      OtelJava.fromJOpenTelemetry[IO](sdk).flatMap { otel =>
        given MeterProvider[IO]  = otel.meterProvider
        given TracerProvider[IO] = otel.tracerProvider
        RuntimeMetrics.register[IO](sdk, runtime.metrics).surround {
          (LoggerFactory[IO].create, otel.meterProvider.get("poofeque")).flatMapN {
            (logger, meter) => configure(using logger, meter)
          }
        }
      }
    }

  private def configure(using
      logger: Logger[IO],
      meter: Meter[IO],
      meters: MeterProvider[IO],
      tracers: TracerProvider[IO]
  ): IO[ExitCode] =
    IO(sys.env).flatMap { env =>
      BotConfig.fromEnv(env) match
        case Left(error)   => logger.error(s"Invalid configuration: $error").as(ExitCode.Error)
        case Right(config) =>
          LogbackLogLevels.slf4jContext[IO].flatMap {
            case None          => logger.error("SLF4J is not bound to logback").as(ExitCode.Error)
            case Some(context) => LogbackLogLevels.create[IO](context).flatMap(start(config, _))
          }
    }

  private def start(config: BotConfig, levels: LogLevels[IO])(using
      Logger[IO],
      Meter[IO],
      MeterProvider[IO],
      TracerProvider[IO]
  ): IO[ExitCode] =
    (EmberClientBuilder.default[IO].build, Database.sessions[IO](config.database)).tupled.use {
      (client, sessions) =>
        sessions.use(Migrations[IO](Migrations.All, Logger[IO]).run).attempt.flatMap {
          case Left(error) =>
            Logger[IO].error(error)("Database migration failed").as(ExitCode.Error)
          case Right(_) => launch(config, levels, client, SkunkMovieStore[IO](sessions))
        }
    }

  private def launch(
      config: BotConfig,
      levels: LogLevels[IO],
      client: Client[IO],
      store: MovieStore[IO]
  )(using Logger[IO], Meter[IO]): IO[ExitCode] =
    for
      random        <- Random.scalaUtilRandom[IO]
      gatewayClient <- DiscordGatewayClient.create[IO](
        Fs2GatewaySocket.open[IO](_),
        config.token,
        IO.sleep(ReconnectDelay),
        random
      )
      restClient <- DiscordRestMetrics[IO](client).flatMap(DiscordRestLog[IO](_))
      rest = DiscordRestClient[IO](
        Http4sBackend.usingClient[IO](restClient),
        config.token,
        Uri.unsafeParse(DiscordEndpoints.baseUrl)
      )
      gateway = LiveDiscordGateway[IO](rest, config.applicationId, gatewayClient)
      drawDuration <- MoviePublisher.durationHistogram[IO]
      candidates = MovieCandidates[IO](store, Logger[IO])
      publisher  = MoviePublisher[IO](
        gateway,
        candidates,
        store,
        random,
        Logger[IO],
        config.movie,
        drawDuration
      )
      sync = ForumSync[IO](gateway, store, Logger[IO], config.guildId, config.movie.forumId)
      trial   <- MovieTrialRpc.create[IO](store, random)
      created <- PoofequeBot
        .create[IO](
          gateway,
          config.guildId,
          List(
            PingInteraction[IO](gateway),
            MovieInteraction[IO](gateway, publisher, Logger[IO], config.movie)
          )
        )
      code <- created match
        case Left(error) => Logger[IO].error(s"Bot setup failed: $error").as(ExitCode.Error)
        case Right(bot)  =>
          val movie = MovieRpc[IO](publisher, candidates, config.guildId, config.movie)
          Routes
            .httpApp(movie, trial, AdminRpc[IO](levels, sync), Logger[IO])
            .use(serve(initialSync(sync).background.surround(bot.run), _))
    yield code

  /** Синхронизация на старте. Её ошибка не останавливает бота: розыгрыш увидит прошлый снимок. */
  private def initialSync(sync: ForumSync[IO])(using Logger[IO]): IO[Unit] =
    sync.run.void.handleErrorWith(e => Logger[IO].error(e)("Initial forum sync failed"))

  /** HTTP-сервер живёт, пока работает бот. Остановка бота останавливает процесс. */
  private def serve(bot: IO[Unit], httpApp: HttpApp[IO])(using Logger[IO]): IO[ExitCode] =
    EmberServerBuilder
      .default[IO]
      .withHost(host"0.0.0.0")
      .withPort(port"8080")
      .withHttpApp(httpApp)
      .withShutdownTimeout(10.seconds)
      .build
      .use { _ =>
        Logger[IO].info("HTTP server on 0.0.0.0:8080, bot starting") >>
          bot.as(ExitCode.Error)
      }
      .handleErrorWith(e => Logger[IO].error(e)("Bot stopped with an error").as(ExitCode.Error))
