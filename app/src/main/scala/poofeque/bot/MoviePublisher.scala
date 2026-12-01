package poofeque.bot

import cats.MonadThrow
import cats.effect.Clock
import cats.effect.std.Random
import cats.syntax.applicative.*
import cats.syntax.applicativeError.*
import cats.syntax.either.*
import cats.syntax.flatMap.*
import cats.syntax.functor.*
import java.util.concurrent.TimeUnit
import org.typelevel.log4cats.Logger
import org.typelevel.otel4s.Attribute
import org.typelevel.otel4s.metrics.{BucketBoundaries, Histogram, Meter}
import poofeque.bot.discord.DiscordGateway

/**
 * Сценарий `/movie`: выбирает фильм из постов форума с тегом, заменяет тег его треда и публикует
 * анонс киновочинга. Его вызывают и slash-команда, и `MovieService.Draw`.
 *
 * Длительность каждого розыгрыша пишется в `duration` с исходом в атрибуте `outcome`.
 */
final class MoviePublisher[F[_]: MonadThrow: Clock](
    gateway: DiscordGateway[F],
    random: Random[F],
    logger: Logger[F],
    config: MovieConfig,
    duration: Histogram[F, Double]
):

  def publish(input: MovieInput): F[MovieOutcome] =
    Clock[F].timed(run(input).attempt).flatMap { (elapsed, result) =>
      val seconds = elapsed.toNanos.toDouble / TimeUnit.SECONDS.toNanos(1)
      duration.record(seconds, Attribute("outcome", MoviePublisher.outcome(result))) >>
        result.liftTo[F]
    }

  private def run(input: MovieInput): F[MovieOutcome] =
    draw(input.forumId, input.guildId, input.tagId).flatMap {
      case None        => MovieOutcome.NoFilms.pure[F]
      case Some(movie) =>
        gateway.setThreadTags(movie.threadId, List(input.replacementTagId)).attempt.flatMap {
          case Right(_) =>
            gateway
              .postMessage(
                input.channelId,
                MoviePublisher.announcement(config, input.guildId, movie.threadId)
              )
              .as(MovieOutcome.Published(movie))
          case Left(error) =>
            logger
              .error(error)(s"movie: cannot retag thread ${movie.threadId}")
              .as(MovieOutcome.RetagFailed(movie))
        }
    }

  private val candidates = MovieCandidates[F](gateway, logger)

  private def draw(forumId: String, guildId: String, tagId: String): F[Option[MovieChance]] =
    for
      chances <- candidates.chances(guildId, forumId, tagId)
      point   <- random.nextDouble
    yield MovieDraw.pick(chances, point)

object MoviePublisher:

  /** Розыгрыш читает форум и правит Discord: от долей секунды до десятков секунд. */
  private val Buckets: BucketBoundaries =
    BucketBoundaries(0.1, 0.25, 0.5, 1, 2, 3, 5, 7.5, 10, 15, 20, 30, 60)

  /** Гистограмма `poofeque.movie.draw.duration` для [[MoviePublisher]]. */
  def durationHistogram[F[_]: Meter]: F[Histogram[F, Double]] =
    Meter[F]
      .histogram[Double]("poofeque.movie.draw.duration")
      .withUnit("s")
      .withDescription("Duration of a movie draw by outcome")
      .withExplicitBucketBoundaries(Buckets)
      .create

  private def outcome(result: Either[Throwable, MovieOutcome]): String = result match
    case Left(_)                            => "error"
    case Right(MovieOutcome.NoFilms)        => "no_films"
    case Right(MovieOutcome.Published(_))   => "published"
    case Right(MovieOutcome.RetagFailed(_)) => "retag_failed"

  private val Blank = "⠀"

  /** Текст анонса. Пустые строки держатся на невидимом `Blank`, Discord схлопывает обычные. */
  def announcement(config: MovieConfig, guildId: String, threadId: String): String =
    val eventUrl = s"https://discord.com/events/$guildId/${config.eventId}"
    List(
      s"# Киновочинг ${config.emoji}",
      s"Просмотр фильма начался![$Blank]($eventUrl)",
      s"-# В голосовом канале планируем смотреть <#$threadId>",
      Blank,
      s"-# <@&${config.pingRoleId}>",
      Blank
    ).mkString("\n")
