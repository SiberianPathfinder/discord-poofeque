package poofeque.bot

import cats.effect.IO
import cats.effect.std.Random
import org.typelevel.log4cats.slf4j.Slf4jFactory
import org.typelevel.otel4s.metrics.Histogram
import poofeque.bot.discord.DiscordGateway

/** Фильмы и сценарии `/movie` поверх фейков для тестов. */
object MovieFixture:

  val tag = "200"

  /** Единственный пост с тегом и реакциями: выбор детерминирован. */
  val posts: List[MoviePost] = List(
    MoviePost("1", "Alien", "701", "user701", List(tag), 3),
    MoviePost("2", "Other", "702", "user702", Nil, 5)
  )

  def publisher(
      gateway: DiscordGateway[IO],
      store: MovieStore[IO],
      duration: Histogram[IO, Double] = Histogram.noop
  ): IO[MoviePublisher[IO]] =
    for
      random <- Random.scalaUtilRandom[IO]
      logger <- Slf4jFactory.create[IO].create
    yield MoviePublisher[IO](
      gateway,
      MovieCandidates[IO](store, logger),
      store,
      random,
      logger,
      MovieConfigFixture.config,
      duration
    )
