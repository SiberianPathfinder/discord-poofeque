package poofeque.discord

import io.opentelemetry.sdk.metrics.data.MetricData
import scala.jdk.CollectionConverters.*

/** Точки метрик из testkit otel4s в виде `атрибуты -> значение` для сравнения в тестах. */
object Metrics:

  /** Атрибуты точки как `ключ -> значение строкой`. */
  type Labels = Map[String, String]

  /** Значения счётчика по атрибутам. */
  def sums(metrics: List[MetricData], name: String): Map[Labels, Long] =
    find(metrics, name).toList
      .flatMap(_.getLongSumData.getPoints.asScala)
      .map(p => labels(p.getAttributes) -> p.getValue)
      .toMap

  /** Число записей гистограммы по атрибутам. */
  def counts(metrics: List[MetricData], name: String): Map[Labels, Long] =
    find(metrics, name).toList
      .flatMap(_.getHistogramData.getPoints.asScala)
      .map(p => labels(p.getAttributes) -> p.getCount)
      .toMap

  private def find(metrics: List[MetricData], name: String): Option[MetricData] =
    metrics.find(_.getName.contentEquals(name))

  private def labels(attributes: io.opentelemetry.api.common.Attributes): Labels =
    attributes.asMap.asScala.map((k, v) => k.getKey -> v.toString).toMap
