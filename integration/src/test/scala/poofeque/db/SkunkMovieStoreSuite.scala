package poofeque.db

import cats.effect.IO
import munit.{AnyFixture, CatsEffectSuite}
import poofeque.bot.{AuthorPick, Cinemawatching, MovieChance, MoviePost}
import skunk.codec.all.{float8, int4, int8, text}
import skunk.implicits.*

class SkunkMovieStoreSuite extends CatsEffectSuite:

  private val db = ResourceSuiteLocalFixture("postgres", Postgres.migrated)

  override def munitFixtures: Seq[AnyFixture[?]] = List(db)

  /** Хранилище над пустыми таблицами. */
  private def store: IO[SkunkMovieStore[IO]] =
    db()
      .use(_.execute(sql"truncate cinemawatching_candidates, cinemawatchings, movies".command))
      .as(SkunkMovieStore[IO](db()))

  private val alien  = MoviePost("1", "Alien", "701", "user701", List("200"), 3)
  private val brazil = MoviePost("3", "Brazil", "703", "user703", List("200", "201"), 1)
  private val heat   = MoviePost("4", "Heat", "704", "user704", Nil, 7)

  test("tagged returns the synced posts with the tag") {
    for
      s       <- store
      removed <- s.sync(List(alien, brazil, heat))
      drama   <- s.tagged("200")
      comedy  <- s.tagged("201")
      none    <- s.tagged("999")
    yield
      assertEquals(removed, 0)
      assertEquals(drama.sortBy(_.threadId), List(alien, brazil))
      assertEquals(comedy, List(brazil))
      assertEquals(none, Nil)
  }

  test("sync overwrites changed posts") {
    val renamed =
      alien.copy(title = "Aliens", authorName = "ripley", tagIds = List("201"), reactions = 9)
    for
      s      <- store
      _      <- s.sync(List(alien))
      _      <- s.sync(List(renamed))
      drama  <- s.tagged("200")
      comedy <- s.tagged("201")
    yield
      assertEquals(drama, Nil)
      assertEquals(comedy, List(renamed))
  }

  test("posts missing from a sync are removed from the draw and come back when they return") {
    for
      s        <- store
      _        <- s.sync(List(alien, brazil))
      removed  <- s.sync(List(brazil))
      without  <- s.tagged("200")
      again    <- s.sync(List(brazil))
      restored <- s.sync(List(alien, brazil)) >> s.tagged("200")
      empty    <- s.sync(Nil)
    yield
      assertEquals(removed, 1)
      assertEquals(without, List(brazil))
      assertEquals(again, 0, "an already removed post is not counted twice")
      assertEquals(restored.sortBy(_.threadId), List(alien, brazil))
      assertEquals(empty, 2)
  }

  test("record keeps the draw with its candidates and retags the movie") {
    val chances =
      List(
        MovieChance("1", "Alien", "701", "user701", 3, 0.75),
        MovieChance("3", "Brazil", "703", "user703", 1, 0.25)
      )
    for
      s    <- store
      _    <- s.sync(List(alien, brazil))
      _    <- s.record(Cinemawatching("200", chances.head, chances, "502", Set("703")))
      rows <- db().use(
        _.execute(sql"select tag_id, thread_id from cinemawatchings".query(text *: text))
      )
      cands <- db().use(
        _.execute(
          sql"""select c.thread_id, c.reactions, c.chance from cinemawatching_candidates c
                join cinemawatchings w on w.id = c.cinemawatching_id
                order by c.thread_id""".query(text *: int4 *: float8)
        )
      )
      drama   <- s.tagged("200")
      retaged <- s.tagged("502")
    yield
      assertEquals(rows, List(("200", "1")))
      assertEquals(cands, List(("1", 3, 0.75), ("3", 1, 0.25)))
      assertEquals(drama, List(brazil))
      assertEquals(retaged, List(alien.copy(tagIds = List("502"))))
  }

  test("each draw gets its own id") {
    val chances = List(MovieChance("1", "Alien", "701", "user701", 3, 1.0))
    for
      s   <- store
      _   <- s.sync(List(alien))
      _   <- s.record(Cinemawatching("200", chances.head, chances, "502", Set("703")))
      _   <- s.record(Cinemawatching("502", chances.head, chances, "503", Set()))
      ids <- db().use(
        _.execute(sql"select distinct cinemawatching_id from cinemawatching_candidates".query(int8))
      )
    yield assertEquals(ids.size, 2)
  }

  test("unwatched skips removed, already drawn and watched-tagged posts") {
    val chances = List(MovieChance("1", "Alien", "701", "user701", 3, 1.0))
    val watched = heat.copy(tagIds = List("502"))
    val gone    = MoviePost("5", "Casino", "705", "user705", List("200"), 0)
    for
      s      <- store
      _      <- s.sync(List(alien, brazil, watched, gone))
      _      <- s.sync(List(alien, brazil, watched))
      before <- s.unwatched("502")
      _      <- s.record(Cinemawatching("200", chances.head, chances, "503", Set("703")))
      after  <- s.unwatched("502")
    yield
      assertEquals(before.map(_.threadId).sorted, List("1", "3"))
      assertEquals(after, List(brazil))
  }

  test("author picks come from authors draws in order with their remaining authors") {
    def chance(post: MoviePost) =
      MovieChance(post.threadId, post.title, post.authorId, post.authorName, post.reactions, 0.5)
    val (a, b, h) = (chance(alien), chance(brazil), chance(heat))
    for
      s <- store
      _ <- s.sync(List(alien, brazil, heat))
      // Розыгрыш до перехода на authors в счётчики не входит
      _ <- db().use(
        _.execute(
          sql"""insert into cinemawatchings (tag_id, thread_id, strategy)
                values ('200', '3', 'simple')""".command
        )
      )
      _     <- s.record(Cinemawatching("200", a, List(a, b), "502", Set("703", "704")))
      _     <- s.record(Cinemawatching("201", b, List(b), "502", Set("704")))
      _     <- s.record(Cinemawatching("202", h, List(h), "502", Set()))
      picks <- s.authorPicks
    yield assertEquals(
      picks,
      List(
        AuthorPick("701", Set("703", "704")),
        AuthorPick("703", Set("704")),
        AuthorPick("704", Set())
      )
    )
  }
