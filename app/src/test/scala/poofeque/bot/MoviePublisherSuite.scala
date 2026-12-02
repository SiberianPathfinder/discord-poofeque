package poofeque.bot

import cats.effect.IO
import munit.CatsEffectSuite
import org.typelevel.otel4s.metrics.Meter
import org.typelevel.otel4s.oteljava.testkit.metrics.MetricsTestkit
import poofeque.bot.discord.FakeDiscordGateway
import scala.jdk.CollectionConverters.*

class MoviePublisherSuite extends CatsEffectSuite:

  private val config = MovieConfigFixture.config
  private val tag    = MovieFixture.tag
  private val input  = MovieInput("123", tag, config.channelId, "502")

  /** Число розыгрышей по исходу после одного вызова `publish`. */
  private def drawsByOutcome(gw: FakeDiscordGateway, store: MovieStore[IO]): IO[Map[String, Long]] =
    MetricsTestkit.inMemory[IO]().use { testkit =>
      for
        meter     <- testkit.meterProvider.get("test")
        histogram <-
          given Meter[IO] = meter
          MoviePublisher.durationHistogram[IO]
        _       <- MovieFixture.publisher(gw, store, histogram).flatMap(_.publish(input))
        metrics <- testkit.collectMetrics
      yield metrics
        .filter(_.getName.contentEquals("poofeque.movie.draw.duration"))
        .flatMap(_.getHistogramData.getPoints.asScala)
        .map(p => p.getAttributes.asMap.asScala.values.mkString -> p.getCount)
        .toMap
    }

  test("a published draw is recorded with all candidates and the new tag") {
    val brazil = MoviePost("3", "Brazil", "703", "user703", List(tag), 0)
    for
      gw       <- FakeDiscordGateway.create(Nil)
      store    <- InMemoryMovieStore.create(brazil :: MovieFixture.posts)
      outcome  <- MovieFixture.publisher(gw, store).flatMap(_.publish(input))
      recorded <- store.recorded.get
      alien    <- store.movies.get.map(_.get("1"))
    yield
      val chances =
        List(
          MovieChance("1", "Alien", "701", "user701", 3, 1.0),
          MovieChance("3", "Brazil", "703", "user703", 0, 0.0)
        )
      assertEquals(outcome, MovieOutcome.Published(chances.head))
      assertEquals(recorded, List(Cinemawatching(tag, chances.head, chances, "502")))
      assertEquals(alien.map(_.tagIds), Some(List("502")))
  }

  test("a failed retag is not recorded") {
    for
      gw       <- FakeDiscordGateway.create(Nil, failTagEdits = true)
      store    <- InMemoryMovieStore.create(MovieFixture.posts)
      _        <- MovieFixture.publisher(gw, store).flatMap(_.publish(input))
      recorded <- store.recorded.get
    yield assertEquals(recorded, Nil)
  }

  test("records the draw duration with the published outcome") {
    for
      gw    <- FakeDiscordGateway.create(Nil)
      store <- InMemoryMovieStore.create(MovieFixture.posts)
      draws <- drawsByOutcome(gw, store)
    yield assertEquals(draws, Map("published" -> 1L))
  }

  test("records the draw duration with the retag failure outcome") {
    for
      gw    <- FakeDiscordGateway.create(Nil, failTagEdits = true)
      store <- InMemoryMovieStore.create(MovieFixture.posts)
      draws <- drawsByOutcome(gw, store)
    yield assertEquals(draws, Map("retag_failed" -> 1L))
  }

  test("records the draw duration when there are no films") {
    for
      gw    <- FakeDiscordGateway.create(Nil)
      store <- InMemoryMovieStore.create()
      draws <- drawsByOutcome(gw, store)
    yield assertEquals(draws, Map("no_films" -> 1L))
  }
