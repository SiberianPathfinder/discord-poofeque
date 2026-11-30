package poofeque.rpc

import cats.effect.IO
import ch.qos.logback.classic.{Level, LoggerContext}
import connectrpc.Code
import me.ivovk.connect_rpc_scala.ConnectException
import munit.CatsEffectSuite
import poofeque.logging.LogbackLogLevels
import poofeque.v1.admin.{
  ListLogLevelsRequest,
  LoggerLevel,
  LogLevel,
  ResetLogLevelsRequest,
  SetLogLevelRequest
}

class AdminRpcSuite extends CatsEffectSuite:

  // Свой контекст logback на тест: уровни логгеров самих тестов не меняются.
  private def rpc: IO[AdminRpc[IO]] =
    IO {
      val context = new LoggerContext()
      context.getLogger("ROOT").setLevel(Level.INFO)
      context.getLogger("poofeque").setLevel(Level.DEBUG)
      context
    }.flatMap(LogbackLogLevels.create[IO]).map(AdminRpc[IO](_))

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
