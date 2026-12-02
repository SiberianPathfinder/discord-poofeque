package poofeque.rpc

import cats.MonadThrow
import cats.syntax.applicativeError.*
import cats.syntax.functor.*
import ch.qos.logback.classic.Level
import connectrpc.Code
import me.ivovk.connect_rpc_scala.ConnectException
import poofeque.bot.ForumSync
import poofeque.logging.LogLevels
import poofeque.v1.admin.{
  AdminServiceConnect,
  ListLogLevelsRequest,
  ListLogLevelsResponse,
  LoggerLevel,
  LogLevel,
  ResetLogLevelsRequest,
  ResetLogLevelsResponse,
  SetLogLevelRequest,
  SetLogLevelResponse,
  SyncForumRequest,
  SyncForumResponse
}

/** `AdminService`: обслуживание бота. */
final class AdminRpc[F[_]: MonadThrow](levels: LogLevels[F], sync: ForumSync[F])
    extends AdminServiceConnect.SimpleService[F]:

  def listLogLevels(request: ListLogLevelsRequest): F[ListLogLevelsResponse] =
    levels.list.map { loggers =>
      ListLogLevelsResponse(
        loggers.map((name, level) => LoggerLevel(name, AdminRpc.toProto(level)))
      )
    }

  def setLogLevel(request: SetLogLevelRequest): F[SetLogLevelResponse] =
    (request.logger.trim, AdminRpc.fromProto(request.level)) match
      case ("", _)          => invalid("logger is required")
      case (_, None)        => invalid("level is required")
      case (name, Some(lv)) => levels.set(name, lv).as(SetLogLevelResponse())

  def resetLogLevels(request: ResetLogLevelsRequest): F[ResetLogLevelsResponse] =
    levels.reset.as(ResetLogLevelsResponse())

  def syncForum(request: SyncForumRequest): F[SyncForumResponse] =
    sync.run.map(report => SyncForumResponse(report.movies, report.removed))

  private def invalid[A](message: String): F[A] =
    ConnectException(Code.InvalidArgument, message).raiseError

object AdminRpc:

  def fromProto(level: LogLevel): Option[Level] = level match
    case LogLevel.LOG_LEVEL_TRACE => Some(Level.TRACE)
    case LogLevel.LOG_LEVEL_DEBUG => Some(Level.DEBUG)
    case LogLevel.LOG_LEVEL_INFO  => Some(Level.INFO)
    case LogLevel.LOG_LEVEL_WARN  => Some(Level.WARN)
    case LogLevel.LOG_LEVEL_ERROR => Some(Level.ERROR)
    case LogLevel.LOG_LEVEL_OFF   => Some(Level.OFF)
    case _                        => None

  def toProto(level: Level): LogLevel = level.toInt match
    case Level.TRACE_INT => LogLevel.LOG_LEVEL_TRACE
    case Level.DEBUG_INT => LogLevel.LOG_LEVEL_DEBUG
    case Level.INFO_INT  => LogLevel.LOG_LEVEL_INFO
    case Level.WARN_INT  => LogLevel.LOG_LEVEL_WARN
    case Level.ERROR_INT => LogLevel.LOG_LEVEL_ERROR
    case Level.OFF_INT   => LogLevel.LOG_LEVEL_OFF
    case _               => LogLevel.LOG_LEVEL_UNSPECIFIED
