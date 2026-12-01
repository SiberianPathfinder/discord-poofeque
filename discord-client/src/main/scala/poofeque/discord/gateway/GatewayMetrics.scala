package poofeque.discord.gateway

import cats.Monad
import cats.syntax.flatMap.*
import cats.syntax.functor.*
import java.util.concurrent.TimeUnit
import org.typelevel.otel4s.Attribute
import org.typelevel.otel4s.metrics.{BucketBoundaries, Counter, Histogram, Meter}
import scala.concurrent.duration.FiniteDuration

/**
 * Метрики Gateway:
 *   - `discord.gateway.heartbeat.latency` — время от heartbeat до ACK в секундах, по сути пинг до
 *     Discord;
 *   - `discord.gateway.disconnects` — закрытые соединения по исходу `discord.gateway.outcome`:
 *     `resume`, `reidentify`, `fatal` или `error`, если соединение упало с ошибкой.
 */
final private[gateway] class GatewayMetrics[F[_]](
    latency: Histogram[F, Double],
    disconnects: Counter[F, Long]
):

  def heartbeatAcknowledged(elapsed: FiniteDuration): F[Unit] =
    latency.record(elapsed.toNanos.toDouble / TimeUnit.SECONDS.toNanos(1))

  def disconnected(outcome: Outcome): F[Unit] =
    val name = outcome match
      case Outcome.Resume     => "resume"
      case Outcome.Reidentify => "reidentify"
      case Outcome.Fatal(_)   => "fatal"
    disconnects.inc(Attribute(GatewayMetrics.OutcomeKey, name))

  def failed: F[Unit] = disconnects.inc(Attribute(GatewayMetrics.OutcomeKey, "error"))

private[gateway] object GatewayMetrics:

  private val OutcomeKey = "discord.gateway.outcome"

  private val LatencyBuckets: BucketBoundaries =
    BucketBoundaries(0.01, 0.025, 0.05, 0.075, 0.1, 0.15, 0.2, 0.3, 0.5, 1, 2.5)

  def create[F[_]: Monad: Meter]: F[GatewayMetrics[F]] =
    for
      latency <- Meter[F]
        .histogram[Double]("discord.gateway.heartbeat.latency")
        .withUnit("s")
        .withDescription("Time from a gateway heartbeat to its ACK")
        .withExplicitBucketBoundaries(LatencyBuckets)
        .create
      disconnects <- Meter[F]
        .counter[Long]("discord.gateway.disconnects")
        .withDescription("Closed gateway connections by outcome")
        .create
    yield GatewayMetrics(latency, disconnects)
