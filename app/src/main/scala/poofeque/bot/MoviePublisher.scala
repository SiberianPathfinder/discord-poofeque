package poofeque.bot

import cats.MonadThrow
import cats.effect.Clock
import cats.effect.std.Random
import cats.syntax.applicative.*
import cats.syntax.applicativeError.*
import cats.syntax.either.*
import cats.syntax.eq.*
import cats.syntax.flatMap.*
import cats.syntax.functor.*
import java.util.concurrent.TimeUnit
import org.typelevel.log4cats.Logger
import org.typelevel.otel4s.Attribute
import org.typelevel.otel4s.metrics.{BucketBoundaries, Histogram, Meter}
import poofeque.bot.discord.DiscordGateway

/**
 * Сценарий `/movie`: выбирает фильм из [[MovieCandidates]] под тегом, заменяет тег его треда,
 * записывает киновочинг в историю и публикует анонс. Его вызывают и slash-команда, и
 * `MovieService.Draw`.
 *
 * Длительность каждого розыгрыша пишется в `duration` с исходом в атрибуте `outcome`.
 */
final class MoviePublisher[F[_]: MonadThrow: Clock](
    gateway: DiscordGateway[F],
    candidates: MovieCandidates[F],
    store: MovieStore[F],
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
    for
      chances <- candidates.chances(input.tagId)
      point   <- random.nextDouble
      outcome <- MovieDraw.pickByChance(chances, point) match
        case None        => MovieOutcome.NoFilms.pure[F]
        case Some(movie) => publish(input, movie, chances)
    yield outcome

  /**
   * История пишется до анонса: если БД недоступна, анонса без записи не будет. Посмотренными, кроме
   * выпавших раньше, считаются фильмы с тегом замены из конфига, а не из запроса.
   */
  private def publish(
      input: MovieInput,
      movie: MovieChance,
      chances: List[MovieChance]
  ): F[MovieOutcome] =
    gateway.setThreadTags(movie.threadId, List(input.replacementTagId)).attempt.flatMap {
      case Right(_) =>
        store
          .unwatched(config.replacementTagId)
          .map(_.filterNot(_.threadId === movie.threadId).map(_.authorId).toSet)
          .flatMap { remaining =>
            store.record(
              Cinemawatching(input.tagId, movie, chances, input.replacementTagId, remaining)
            )
          } >>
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

object MoviePublisher:

  /** Розыгрыш читает БД и правит Discord: обычно доли секунды, при лимитах Discord дольше. */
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
