package poofeque.logging

import cats.effect.Sync
import cats.syntax.eq.*
import cats.syntax.functor.*
import ch.qos.logback.classic.{Level, LoggerContext}
import org.slf4j.LoggerFactory
import scala.jdk.CollectionConverters.*

/** Уровни логгеров во время работы. Изменения живут до рестарта. */
trait LogLevels[F[_]]:

  /** Логгеры с явно заданным уровнем, корневой первым, остальные по имени. */
  def list: F[List[(String, Level)]]

  /** Задаёт уровень логгера. Корневой логгер — `ROOT`. */
  def set(logger: String, level: Level): F[Unit]

  /** Возвращает уровни, заданные при старте, и снимает остальные. */
  def reset: F[Unit]

/** [[LogLevels]] поверх контекста logback. */
final class LogbackLogLevels[F[_]: Sync] private (
    context: LoggerContext,
    initial: List[(String, Level)]
) extends LogLevels[F]:

  def list: F[List[(String, Level)]] = Sync[F].delay(LogbackLogLevels.explicit(context))

  def set(logger: String, level: Level): F[Unit] =
    Sync[F].delay(context.getLogger(logger).setLevel(level))

  def reset: F[Unit] = Sync[F].delay {
    // Уровень корневого логгера снять нельзя, его задаёт initial
    context.getLoggerList.asScala
      .filterNot(_.getName === org.slf4j.Logger.ROOT_LOGGER_NAME)
      .foreach(_.setLevel(null))
    initial.foreach((name, level) => context.getLogger(name).setLevel(level))
  }

object LogbackLogLevels:

  /** Запоминает текущие уровни как стартовые: к ним вернёт [[LogLevels.reset]]. */
  def create[F[_]: Sync](context: LoggerContext): F[LogLevels[F]] =
    Sync[F].delay(explicit(context)).map(new LogbackLogLevels[F](context, _))

  /** Контекст logback, если SLF4J работает через logback. */
  def slf4jContext[F[_]: Sync]: F[Option[LoggerContext]] =
    Sync[F].delay(LoggerFactory.getILoggerFactory).map {
      case context: LoggerContext => Some(context)
      case _                      => None
    }

  private def explicit(context: LoggerContext): List[(String, Level)] =
    context.getLoggerList.asScala.toList.flatMap(l => Option(l.getLevel).map(l.getName -> _))
