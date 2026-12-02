package poofeque.rpc

import cats.effect.IO
import ch.qos.logback.classic.{Level, LoggerContext}
import connectrpc.Code
import me.ivovk.connect_rpc_scala.ConnectException
import munit.CatsEffectSuite
import org.typelevel.log4cats.slf4j.Slf4jFactory
import poofeque.bot.{ForumSync, InMemoryMovieStore, MovieConfigFixture, MovieFixture}
import poofeque.bot.discord.FakeDiscordGateway
import poofeque.discord.ForumThread
import poofeque.logging.LogbackLogLevels
import poofeque.v1.admin.{
  ListLogLevelsRequest,
  LoggerLevel,
  LogLevel,
  ResetLogLevelsRequest,
  SetLogLevelRequest,
  SyncForumRequest,
  SyncForumResponse
}

class AdminRpcSuite extends CatsEffectSuite:

  // Свой контекст logback на тест: уровни логгеров самих тестов не меняются.
  private def rpc: IO[AdminRpc[IO]] =
    for
      context <- IO {
        val context = new LoggerContext()
        context.getLogger("ROOT").setLevel(Level.INFO)
        context.getLogger("poofeque").setLevel(Level.DEBUG)
        context
      }
      levels <- LogbackLogLevels.create[IO](context)
      sync   <- forumSync
    yield AdminRpc[IO](levels, sync)

  /** На форуме один пост из двух, что есть в хранилище. */
  private def forumSync: IO[ForumSync[IO]] =
    for
      gw <- FakeDiscordGateway.create(
        Nil,
        List(ForumThread("1", "Alien", "701", List(MovieFixture.tag))),
        Map("1" -> 4)
      )
      store  <- InMemoryMovieStore.create(MovieFixture.posts)
      logger <- Slf4jFactory.create[IO].create
    yield ForumSync[IO](gw, store, logger, "123", MovieConfigFixture.config.forumId)

  test("syncForum reports the films on the forum and the removed posts") {
    rpc.flatMap(_.syncForum(SyncForumRequest())).map { resp =>
      assertEquals(resp, SyncForumResponse(movies = 1, removed = 1))
    }
  }

  private val initial = List(
    LoggerLevel("ROOT", LogLevel.LOG_LEVEL_INFO),
    LoggerLevel("poofeque", LogLevel.LOG_LEVEL_DEBUG)
  )

  test("lists loggers with an explicit level, root first") {
    rpc.flatMap(_.listLogLevels(ListLogLevelsRequest())).map { resp =>
      assertEquals(resp.loggers, initial)
    }
  }

  test("sets a level and resets back to the startup levels") {
    for
      admin <- rpc
      _     <- admin.setLogLevel(SetLogLevelRequest("org.http4s", LogLevel.LOG_LEVEL_WARN))
      _     <- admin.setLogLevel(SetLogLevelRequest("root", LogLevel.LOG_LEVEL_ERROR))
      set   <- admin.listLogLevels(ListLogLevelsRequest())
      _     <- admin.resetLogLevels(ResetLogLevelsRequest())
      reset <- admin.listLogLevels(ListLogLevelsRequest())
    yield
      assertEquals(
        set.loggers,
        List(
          LoggerLevel("ROOT", LogLevel.LOG_LEVEL_ERROR),
          LoggerLevel("org.http4s", LogLevel.LOG_LEVEL_WARN),
          LoggerLevel("poofeque", LogLevel.LOG_LEVEL_DEBUG)
        )
      )
      assertEquals(reset.loggers, initial)
  }

  test("an empty logger or an unspecified level is invalid_argument") {
    for
      admin   <- rpc
      noName  <- admin.setLogLevel(SetLogLevelRequest(" ", LogLevel.LOG_LEVEL_INFO)).attempt
      noLevel <- admin.setLogLevel(SetLogLevelRequest("poofeque")).attempt
    yield
      assertEquals(noName, Left(ConnectException(Code.InvalidArgument, "logger is required")))
      assertEquals(noLevel, Left(ConnectException(Code.InvalidArgument, "level is required")))
  }
