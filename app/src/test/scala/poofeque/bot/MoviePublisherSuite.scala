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
      movies   <- store.movies.get
    yield
      // Авторы поровну, фильм без реакций тоже участвует
      val chances =
        List(
          MovieChance("1", "Alien", "701", "user701", 3, 0.5),
          MovieChance("3", "Brazil", "703", "user703", 0, 0.5)
        )
      val picked = outcome match
        case MovieOutcome.Published(movie) => movie
        case other                         => fail(s"expected a published draw, got $other")
      // Фильм 2 не под тегом розыгрыша, но его автор 702 тоже держит круг
      val remaining = Set("701", "702", "703") - picked.authorId
      assertEquals(recorded, List(Cinemawatching(tag, picked, chances, "502", remaining)))
      assertEquals(movies.get(picked.threadId).map(_.tagIds), Some(List("502")))
  }

  /** Тред выбранного фильма после `publish`. */
  private def draw(publisher: MoviePublisher[IO], tagId: String): IO[String] =
    publisher.publish(input.copy(tagId = tagId)).flatMap {
      case MovieOutcome.Published(movie) => IO.pure(movie.threadId)
      case other => IO.raiseError(RuntimeException(s"not published: $other"))
    }

  test("the next draw does not pick the same author again") {
    val pool = List("x1" -> "x", "x2" -> "x", "y1" -> "y", "y2" -> "y").map { (id, author) =>
      MoviePost(id, id, author, author, List(tag), 0)
    }
    for
      gw        <- FakeDiscordGateway.create(Nil)
      store     <- InMemoryMovieStore.create(pool)
      publisher <- MovieFixture.publisher(gw, store)
      first     <- draw(publisher, tag)
      second    <- draw(publisher, tag)
    yield assertNotEquals(first.take(1), second.take(1))
  }

  /** Счётчики, восстановленные из истории хранилища. */
  private def counters(store: MovieStore[IO]): IO[AuthorCounters] =
    store.authorPicks.map(AuthorCounters.replay)

  test("a round ends when every author with unwatched films on the forum is picked") {
    // Под каждым тегом один автор: круг не кончается, пока не выбраны оба
    val pool = List(
      MoviePost("x1", "X1", "x", "x", List(tag), 0),
      MoviePost("x2", "X2", "x", "x", List(tag), 0),
      MoviePost("y1", "Y1", "y", "y", List("201"), 0)
    )
    for
      gw        <- FakeDiscordGateway.create(Nil)
      store     <- InMemoryMovieStore.create(pool)
      publisher <- MovieFixture.publisher(gw, store)
      _         <- draw(publisher, tag)
      first     <- counters(store)
      _         <- draw(publisher, "201")
      second    <- counters(store)
    yield
      assertEquals(first.round, 1)
      assertEquals(first.picks, Map("x" -> 1))
      assertEquals(second.round, 2)
      assertEquals(second.picks, Map.empty[String, Int])
  }

  test("films with the replacement tag from the config do not hold the round") {
    val pool = List(
      MoviePost("x1", "X1", "x", "x", List(tag), 0),
      MoviePost("x2", "X2", "x", "x", List(tag), 0),
      MoviePost("w1", "W1", "w", "w", List(config.replacementTagId), 0)
    )
    for
      gw        <- FakeDiscordGateway.create(Nil)
      store     <- InMemoryMovieStore.create(pool)
      publisher <- MovieFixture.publisher(gw, store)
      _         <- draw(publisher, tag)
      after     <- counters(store)
    yield assertEquals(after.round, 2)
  }

  test("author counters are shared between tags") {
    // Под тегом 200 только фильм x. После него под тегом 201 x пропускает ход
    val pool = List(
      MoviePost("x1", "X1", "x", "x", List(tag), 0),
      MoviePost("x2", "X2", "x", "x", List("201"), 9),
      MoviePost("y1", "Y1", "y", "y", List("201"), 0)
    )
    for
      gw        <- FakeDiscordGateway.create(Nil)
      store     <- InMemoryMovieStore.create(pool)
      publisher <- MovieFixture.publisher(gw, store)
      first     <- draw(publisher, tag)
      second    <- draw(publisher, "201")
    yield assertEquals(List(first, second), List("x1", "y1"))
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
