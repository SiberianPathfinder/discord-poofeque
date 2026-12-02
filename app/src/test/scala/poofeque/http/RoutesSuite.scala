package poofeque.http

import cats.effect.std.Random
import cats.effect.{IO, Resource}
import ch.qos.logback.classic.LoggerContext
import io.circe.Json
import munit.CatsEffectSuite
import org.http4s.circe.CirceEntityCodec.*
import org.http4s.implicits.*
import org.http4s.{HttpApp, Method, Request, Response, Status, Uri}
import org.typelevel.log4cats.LoggerFactory
import org.typelevel.log4cats.slf4j.Slf4jFactory
import poofeque.bot.{
  ForumSync,
  InMemoryMovieStore,
  MovieCandidates,
  MovieConfigFixture,
  MovieFixture
}
import poofeque.bot.discord.FakeDiscordGateway
import poofeque.logging.LogbackLogLevels
import poofeque.rpc.{AdminRpc, MovieRpc, MovieTrialRpc}

/**
 * HTTP-уровень: пути Connect, JSON, коды ошибок и `/health`. Логику сервисов проверяют их тесты.
 */
class RoutesSuite extends CatsEffectSuite:

  private given LoggerFactory[IO] = Slf4jFactory.create[IO]

  private val tag = MovieFixture.tag

  private def app: Resource[IO, HttpApp[IO]] =
    for
      gw        <- Resource.eval(FakeDiscordGateway.create(Nil))
      store     <- Resource.eval(InMemoryMovieStore.create(MovieFixture.posts))
      publisher <- Resource.eval(MovieFixture.publisher(gw, store))
      logger    <- Resource.eval(LoggerFactory[IO].create)
      levels    <- Resource.eval(LogbackLogLevels.create[IO](new LoggerContext()))
      trial     <- Resource.eval(Random.scalaUtilRandom[IO].flatMap(MovieTrialRpc.create(store, _)))
      config = MovieConfigFixture.config
      movie  = MovieRpc[IO](publisher, MovieCandidates[IO](store, logger), "123", config)
      sync   = ForumSync[IO](gw, store, logger, "123", config.forumId)
      http <- Routes.httpApp(movie, trial, AdminRpc[IO](levels, sync), logger)
    yield http

  private def run[A](request: Request[IO])(check: Response[IO] => IO[A]): IO[A] =
    app.use(_.run(request).flatMap(check))

  private def call(procedure: String, body: Json): Request[IO] =
    Request[IO](Method.POST, Uri.unsafeFromString(s"/poofeque.v1.$procedure")).withEntity(body)

  test("health returns 200 with body ok") {
    run(Request[IO](Method.GET, uri"/health")) { resp =>
      resp.bodyText.compile.string.map { body =>
        assertEquals(resp.status, Status.Ok)
        assertEquals(body, "ok")
      }
    }
  }

  test("unknown path returns 404") {
    run(Request[IO](Method.GET, uri"/nope"))(r => IO(assertEquals(r.status, Status.NotFound)))
  }

  test("Draw over Connect JSON returns the outcome in camelCase") {
    run(call("MovieService/Draw", Json.obj("tagId" -> Json.fromString(tag)))) { resp =>
      resp.as[Json].map { json =>
        assertEquals(resp.status, Status.Ok)
        assertEquals(
          json.hcursor.downField("published").downField("movie").get[String]("threadId"),
          Right("1")
        )
      }
    }
  }

  test("Draw without a tag is 400 with the Connect code invalid_argument") {
    run(call("MovieService/Draw", Json.obj())) { resp =>
      resp.as[Json].map { json =>
        assertEquals(resp.status, Status.BadRequest)
        assertEquals(json.hcursor.get[String]("code"), Right("invalid_argument"))
      }
    }
  }

  test("AdminService is served next to MovieService") {
    run(call("AdminService/ListLogLevels", Json.obj())) { resp =>
      IO(assertEquals(resp.status, Status.Ok))
    }
  }

  test("MovieTrialService is served next to MovieService") {
    run(call("MovieTrialService/Pick", Json.obj())) { resp =>
      IO(assertEquals(resp.status, Status.Ok))
    }
  }
