package poofeque.telemetry

import cats.effect.{Resource, Sync}
import io.opentelemetry.instrumentation.logback.appender.v1_0.OpenTelemetryAppender
import io.opentelemetry.sdk.OpenTelemetrySdk
import io.opentelemetry.sdk.autoconfigure.AutoConfiguredOpenTelemetrySdk
import scala.jdk.CollectionConverters.*

/**
 * OpenTelemetry SDK бота. Настраивается стандартными переменными `OTEL_*`, без них ничего не
 * отправляет. Логи logback попадают в SDK через `OpenTelemetryAppender` из `logback.xml`, метрики
 * пишутся через otel4s поверх этого же SDK.
 */
object Telemetry:

  /** Значения по умолчанию. Переменные окружения и system properties их перекрывают. */
  private val Defaults: Map[String, String] = Map(
    "otel.service.name" -> "poofeque",
    // У SDK по умолчанию gRPC, а VictoriaLogs и VictoriaMetrics принимают OTLP только по HTTP
    "otel.exporter.otlp.protocol" -> "http/protobuf",
    "otel.logs.exporter"          -> "none",
    "otel.metrics.exporter"       -> "none",
    "otel.traces.exporter"        -> "none"
  )

  /**
   * SDK на время жизни приложения. При закрытии отправляет накопленное: поэтому shutdown hook SDK
   * отключён, его роль играет финализатор ресурса, который IOApp выполняет при SIGTERM.
   */
  def sdk[F[_]: Sync]: Resource[F, OpenTelemetrySdk] =
    Resource.make(Sync[F].delay {
      val sdk = AutoConfiguredOpenTelemetrySdk
        .builder()
        .addPropertiesSupplier(() => Defaults.asJava)
        .disableShutdownHook()
        .build()
        .getOpenTelemetrySdk
      OpenTelemetryAppender.install(sdk)
      sdk
    })(sdk => Sync[F].blocking(sdk.close()))
