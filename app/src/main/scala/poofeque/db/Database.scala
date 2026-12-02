package poofeque.db

import cats.effect.{Resource, Temporal}
import cats.effect.std.Console
import fs2.io.net.Network
import org.typelevel.otel4s.metrics.MeterProvider
import org.typelevel.otel4s.trace.TracerProvider
import skunk.Session

/** Пул сессий Postgres. Запросы пишут метрику `db.client.operation.duration` и спаны. */
object Database:

  /** Боту хватает пары соединений: розыгрыш, синхронизация и RPC редки. */
  private val PoolSize = 4

  def sessions[F[_]: Temporal: TracerProvider: MeterProvider: Network: Console](
      config: DatabaseConfig
  ): Resource[F, Resource[F, Session[F]]] =
    Session
      .Builder[F]
      .withHost(config.host)
      .withPort(config.port)
      .withDatabase(config.database)
      .withUserAndPassword(config.user, config.password)
      .pooled(PoolSize)
