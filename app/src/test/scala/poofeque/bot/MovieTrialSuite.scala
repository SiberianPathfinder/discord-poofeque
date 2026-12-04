package poofeque.bot

import cats.syntax.eq.*
import cats.syntax.traverse.*
import munit.FunSuite

class MovieTrialSuite extends FunSuite:

  private val alien  = MoviePost("1", "Alien", "701", "user701", Nil, 3)
  private val brazil = MoviePost("3", "Brazil", "703", "user703", Nil, 1)
  private val heat   = MoviePost("4", "Heat", "704", "user704", Nil, 0)

  private def simple(pool: List[MoviePost]) = TrialState.loaded(TrialStrategy.Simple, pool)

  private def authors(pool: List[MoviePost]) =
    TrialState.loaded(TrialStrategy.Authors(0.5), pool)

  private def by(author: String, id: String) = MoviePost(id, id, author, author, Nil, 0)

  test("simple: pick removes the chosen film and returns the chances before the pick") {
    val (state, picked) = MovieTrial.pick(0.9).run(simple(List(alien, brazil))).value
    val chances         = MovieDraw.chances(List(alien, brazil))
    assertEquals(picked.movie, chances.find(_.threadId === "3"))
    assertEquals(picked.candidates, chances)
    assertEquals(
      picked.authors,
      List(AuthorChance("701", "user701", 0, 0.75), AuthorChance("703", "user703", 0, 0.25))
    )
    assertEquals(state.pool, List(alien))
  }

  test("simple: chances are recalculated for the rest of the pool") {
    val picks =
      List.fill(3)(MovieTrial.pick(0.0)).sequence.runA(simple(List(alien, brazil))).value
    assertEquals(picks.map(_.movie.map(_.title)), List(Some("Alien"), Some("Brazil"), None))
    assertEquals(picks(1).candidates.map(_.chance), List(1.0))
    assertEquals(picks(2).candidates, Nil)
  }

  test("simple: films without reactions are never picked and stay in the pool") {
    val start           = simple(List(heat))
    val (state, picked) = MovieTrial.pick(0.5).run(start).value
    assertEquals(picked.movie, None)
    assertEquals(state, start)
  }

  test("authors: a picked author loses weight until every author is picked in the round") {
    val pool = List(by("x", "X1"), by("x", "X2"), by("y", "Y1"), by("y", "Y2"), by("y", "Y3"))
    val run  = List(MovieTrial.pick(0.0), MovieTrial.pick(0.99), MovieTrial.pick(0.0)).sequence
    val (state, picks) = run.run(authors(pool)).value

    assertEquals(picks.map(_.movie.map(_.threadId)), List(Some("X1"), Some("Y3"), Some("X2")))
    assertEquals(picks.map(_.round), List(1, 1, 2))
    // Второй выбор: x только что выбран и пропускает ход
    assertEquals(picks(1).authors.map(a => (a.authorId, a.picks)), List("y" -> 0, "x" -> 1))
    assertEquals(picks(1).authors.map(_.chance), List(1.0, 0.0))
    // После Y3 выбраны оба автора: круг 2, счётчики обнулены
    assertEquals(picks(2).authors.map(_.picks), List(0, 0))
    // X2 — последний фильм x: автор уходит из пула, но счётчик у него остаётся
    assertEquals(state.counters.picks, Map("x" -> 1))
    assertEquals(state.counters.round, 2)
  }

  test("authors: an author without films left keeps the counter but does not hold the round") {
    val start           = authors(List(by("x", "X1"), by("y", "Y1"), by("y", "Y2")))
    val (state, picked) = MovieTrial.pick(0.0).run(start).value
    assertEquals(picked.movie.map(_.threadId), Some("X1"))
    assertEquals(state.counters.picks, Map("x" -> 1))
    assertEquals(state.counters.round, 1)

    val (next, _) = MovieTrial.pick(0.0).run(state).value
    assertEquals(next.counters.round, 2)
  }

  test("authors: films without reactions are picked too") {
    val (state, picked) = MovieTrial.pick(0.5).run(authors(List(heat))).value
    assertEquals(picked.movie.map(_.threadId), Some("4"))
    assertEquals(state.pool, Nil)
  }

  test("authors: equal authors get exactly equal chances and are ordered by name") {
    // Разное число фильмов и реакций: сумма шансов фильмов дала бы хвосты вроде 0.20000000000000007
    val pool = List(
      MoviePost("k1", "K1", "k", "kateko", Nil, 2),
      MoviePost("k2", "K2", "k", "kateko", Nil, 2),
      MoviePost("d1", "D1", "d", "dante", Nil, 0),
      MoviePost("d2", "D2", "d", "dante", Nil, 1),
      MoviePost("d3", "D3", "d", "dante", Nil, 2),
      MoviePost("d4", "D4", "d", "dante", Nil, 2),
      MoviePost("b1", "B1", "b", "barebusheck", Nil, 0),
      MoviePost("i1", "I1", "i", "dikior", Nil, 3),
      MoviePost("s1", "S1", "s", "sibpathfinder", Nil, 0)
    )
    val listed = MovieTrial.authors(authors(pool))
    assertEquals(
      listed.map(a => (a.authorName, a.chance)),
      List("barebusheck", "dante", "dikior", "kateko", "sibpathfinder").map(_ -> 0.2)
    )
  }

  test("simple: author chance is the share of their reactions") {
    val pool = List(alien, brazil, alien.copy(threadId = "5", reactions = 4))
    assertEquals(
      MovieTrial.authors(simple(pool)).map(a => (a.authorId, a.chance)),
      List("701" -> 0.875, "703" -> 0.125)
    )
  }

  test("authors: no author is picked twice in a row while others are left") {
    // decay 1: без запрета point 0 снова взял бы X2 сразу после X1
    val pool = List(
      MoviePost("X1", "X1", "x", "x", Nil, 10),
      MoviePost("X2", "X2", "x", "x", Nil, 0),
      MoviePost("X3", "X3", "x", "x", Nil, 0),
      MoviePost("Y1", "Y1", "y", "y", Nil, 0),
      MoviePost("Y2", "Y2", "y", "y", Nil, 0),
      MoviePost("Z1", "Z1", "z", "z", Nil, 0),
      MoviePost("Z2", "Z2", "z", "z", Nil, 0)
    )
    val start = TrialState.loaded(TrialStrategy.Authors(1.0), pool)
    val picks = List.fill(7)(MovieTrial.pick(0.0)).sequence.runA(start).value
    // В конце остаётся только z, ему можно подряд
    assertEquals(
      picks.flatMap(_.movie.map(_.threadId)),
      List("X1", "Y1", "X2", "Y2", "X3", "Z1", "Z2")
    )
  }
