package poofeque.bot

import cats.effect.IO
import cats.effect.std.Random
import munit.CatsEffectSuite
import org.typelevel.log4cats.LoggerFactory
import org.typelevel.log4cats.slf4j.Slf4jFactory
import org.typelevel.otel4s.metrics.Meter
import org.typelevel.otel4s.oteljava.testkit.metrics.MetricsTestkit
import poofeque.bot.discord.FakeDiscordGateway
import poofeque.discord.ForumThread
import scala.jdk.CollectionConverters.*

class MoviePublisherSuite extends CatsEffectSuite:

  private given LoggerFactory[IO] = Slf4jFactory.create[IO]

  private val config  = MovieConfigFixture.config
  private val tag     = "200"
  private val threads = List(ForumThread("1", "Alien", List(tag)))
  private val input   = MovieInput("123", config.forumId, tag, config.channelId, "502")

  /** Число розыгрышей по исходу после одного вызова `publish`. */
  private def drawsByOutcome(gw: FakeDiscordGateway): IO[Map[String, Long]] =
    MetricsTestkit.inMemory[IO]().use { testkit =>
      for
        meter     <- testkit.meterProvider.get("test")
        histogram <-
          given Meter[IO] = meter
          MoviePublisher.durationHistogram[IO]
        random  <- Random.scalaUtilRandom[IO]
        logger  <- LoggerFactory[IO].create
        _       <- MoviePublisher[IO](gw, random, logger, config, histogram).publish(input)
        metrics <- testkit.collectMetrics
      yield metrics
        .filter(_.getName.contentEquals("poofeque.movie.draw.duration"))
        .flatMap(_.getHistogramData.getPoints.asScala)
        .map(p => p.getAttributes.asMap.asScala.values.mkString -> p.getCount)
        .toMap
    }

  test("records the draw duration with the published outcome") {
    FakeDiscordGateway
      .create(Nil, threads, Map("1" -> 3))
      .flatMap(drawsByOutcome)
      .map(assertEquals(_, Map("published" -> 1L)))
  }

  test("records the draw duration with the retag failure outcome") {
    FakeDiscordGateway
      .create(Nil, threads, Map("1" -> 3), failTagEdits = true)
      .flatMap(drawsByOutcome)
      .map(assertEquals(_, Map("retag_failed" -> 1L)))
  }

  test("records the draw duration when there are no films") {
    FakeDiscordGateway
      .create(Nil, threads, Map.empty)
      .flatMap(drawsByOutcome)
      .map(assertEquals(_, Map("no_films" -> 1L)))
  }
