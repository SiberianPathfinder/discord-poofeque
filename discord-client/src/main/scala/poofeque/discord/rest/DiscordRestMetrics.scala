package poofeque.discord.rest

import cats.effect.{Clock, Resource, Temporal}
import cats.syntax.flatMap.*
import cats.syntax.functor.*
import java.util.concurrent.TimeUnit
import org.http4s.client.Client
import org.http4s.{Request, Response, Uri}
import org.typelevel.otel4s.metrics.{BucketBoundaries, Histogram, Meter}
import org.typelevel.otel4s.{Attribute, Attributes}
import scala.concurrent.duration.FiniteDuration

/**
 * Метрика REST-вызовов Discord: гистограмма `http.client.request.duration` в секундах, от отправки
 * запроса до заголовков ответа. Атрибуты по семантическим соглашениям OpenTelemetry: метод, статус,
 * `url.template` и `error.type` для статусов от 400 и сетевых ошибок. Ответы 429 видны по статусу.
 *
 * В `url.template` вместо id и токенов стоят `{id}` и `{token}`: иначе каждый канал и каждая
 * interaction давали бы свой временной ряд, а токены попадали бы в метрики.
 */
object DiscordRestMetrics:

  /** Границы корзин из семантических соглашений OpenTelemetry для длительности HTTP-запросов. */
  private val Buckets: BucketBoundaries = BucketBoundaries(
    0.005, 0.01, 0.025, 0.05, 0.075, 0.1, 0.25, 0.5, 0.75, 1, 2.5, 5, 7.5, 10
  )

  def apply[F[_]: Temporal: Meter](underlying: Client[F]): F[Client[F]] =
    Meter[F]
      .histogram[Double]("http.client.request.duration")
      .withUnit("s")
      .withDescription("Duration of Discord REST requests")
      .withExplicitBucketBoundaries(Buckets)
      .create
      .map(measured(_, underlying))

  private def measured[F[_]: Temporal](
      histogram: Histogram[F, Double],
      underlying: Client[F]
  ): Client[F] =
    Client { request =>
      Resource
        .eval(Clock[F].monotonic)
        .flatMap { start =>
          underlying.run(request).attempt.evalTap { result =>
            Clock[F].monotonic.flatMap { end =>
              histogram.record(seconds(end - start), attributes(request, result))
            }
          }
        }
        .flatMap {
          case Right(response) => Resource.pure[F, Response[F]](response)
          case Left(error)     => Resource.raiseError[F, Response[F], Throwable](error)
        }
    }

  private def seconds(duration: FiniteDuration): Double =
    duration.toNanos.toDouble / TimeUnit.SECONDS.toNanos(1)

  private def attributes[F[_]](
      request: Request[F],
      result: Either[Throwable, Response[F]]
  ): Attributes =
    val common = Attributes(
      Attribute("http.request.method", request.method.name),
      Attribute("url.template", template(request.uri.path))
    )
    result match
      case Left(error) =>
        common.added(Attribute("error.type", error.getClass.getName))
      case Right(response) =>
        val code   = response.status.code
        val status = common.added(Attribute("http.response.status_code", code.toLong))
        if code >= 400 then status.added(Attribute("error.type", code.toString)) else status

  /** Сегменты, за которыми в пути идут id и токен: `/interactions/{id}/{token}/...`. */
  private val TokenOwners: Set[String] = Set("interactions", "webhooks")

  /** Путь без префикса API, с `{id}` вместо snowflake и `{token}` вместо токена interaction. */
  private[rest] def template(path: Uri.Path): String =
    val segments = path.segments.toList.map(_.decoded())
    val relative = segments match
      case "api" :: version :: rest if version.startsWith("v") => rest
      case other                                               => other
    normalize(relative).mkString("/", "/", "")

  private def normalize(segments: List[String]): List[String] = segments match
    case owner :: id :: _ :: rest if TokenOwners.contains(owner) && isId(id) =>
      owner :: "{id}" :: "{token}" :: normalize(rest)
    case segment :: rest => (if isId(segment) then "{id}" else segment) :: normalize(rest)
    case Nil             => Nil

  private def isId(segment: String): Boolean =
    segment.nonEmpty && segment.forall(_.isDigit)
