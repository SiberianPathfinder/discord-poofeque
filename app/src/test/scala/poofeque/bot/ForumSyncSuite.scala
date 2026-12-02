package poofeque.bot

import cats.effect.IO
import munit.CatsEffectSuite
import org.typelevel.log4cats.slf4j.Slf4jFactory
import poofeque.bot.discord.FakeDiscordGateway
import poofeque.discord.ForumThread

class ForumSyncSuite extends CatsEffectSuite:

  private val threads = List(
    ForumThread("1", "Alien", "701", List("200")),
    ForumThread("3", "Brazil", "703", List("200", "201")),
    ForumThread("4", "Heat", "704", Nil)
  )

  private def sync(gw: FakeDiscordGateway, store: MovieStore[IO]): IO[ForumSyncReport] =
    Slf4jFactory
      .create[IO]
      .create
      .flatMap(ForumSync[IO](gw, store, _, "123", MovieConfigFixture.config.forumId).run)

  test("stores every thread of the forum with its author, tags and reactions") {
    for
      gw     <- FakeDiscordGateway.create(Nil, threads, Map("1" -> 2, "3" -> 0, "4" -> 7))
      store  <- InMemoryMovieStore.create()
      report <- sync(gw, store)
      movies <- store.movies.get
    yield
      assertEquals(report, ForumSyncReport(movies = 3, removed = 0))
      assertEquals(
        movies.values.toList.sortBy(_.threadId),
        List(
          MoviePost("1", "Alien", "701", "user701", List("200"), 2),
          MoviePost("3", "Brazil", "703", "user703", List("200", "201"), 0),
          MoviePost("4", "Heat", "704", "user704", Nil, 7)
        )
      )
  }

  test("asks Discord for each author's username once") {
    val twice = threads :+ ForumThread("5", "Ran", "701", List("200"))
    for
      gw      <- FakeDiscordGateway.create(Nil, twice, Map("1" -> 2, "3" -> 0, "4" -> 7, "5" -> 1))
      store   <- InMemoryMovieStore.create()
      _       <- sync(gw, store)
      lookups <- gw.usernameLookups.get
      ran     <- store.movies.get.map(_.get("5"))
    yield
      assertEquals(lookups.sorted, List("701", "703", "704"))
      assertEquals(ran.map(_.authorName), Some("user701"))
  }

  test("a thread without a first message is not a film") {
    for
      gw     <- FakeDiscordGateway.create(Nil, threads, Map("1" -> 2, "4" -> 7))
      store  <- InMemoryMovieStore.create()
      report <- sync(gw, store)
      movies <- store.movies.get
    yield
      assertEquals(report.movies, 2)
      assertEquals(movies.keySet, Set("1", "4"))
  }

  test("posts that left the forum are reported as removed") {
    for
      gw     <- FakeDiscordGateway.create(Nil, threads.take(1), Map("1" -> 2))
      store  <- InMemoryMovieStore.create(MovieFixture.posts)
      report <- sync(gw, store)
    yield assertEquals(report, ForumSyncReport(movies = 1, removed = 1))
  }
