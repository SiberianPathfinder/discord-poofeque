package poofeque.telemetry

import cats.effect.unsafe.metrics.IORuntimeMetrics as CatsIORuntimeMetrics
import cats.effect.{Resource, Sync}
import io.opentelemetry.api.OpenTelemetry
import io.opentelemetry.instrumentation.runtimetelemetry.RuntimeTelemetry
import org.typelevel.otel4s.instrumentation.ce.IORuntimeMetrics
import org.typelevel.otel4s.metrics.MeterProvider

/**
 * Метрики рантайма, пока ресурс открыт: JVM (`jvm.memory.*`, `jvm.gc.*`, `jvm.thread.*`,
 * `jvm.cpu.*`) и cats-effect (пул compute, голодание CPU).
 */
object RuntimeMetrics:

  def register[F[_]: Sync: MeterProvider](
      openTelemetry: OpenTelemetry,
      runtime: CatsIORuntimeMetrics
  ): Resource[F, Unit] =
    Resource
      .fromAutoCloseable(Sync[F].delay(RuntimeTelemetry.create(openTelemetry)))
      .flatMap(_ => IORuntimeMetrics.register[F](runtime, IORuntimeMetrics.Config.default))
