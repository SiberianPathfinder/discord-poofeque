package poofeque.bot

import cats.syntax.eq.*
import munit.FunSuite

class MovieDrawSuite extends FunSuite:

  private def post(id: String, name: String, reactions: Int) =
    MoviePost(id, name, "700", "user700", List("tag"), reactions)

  private val posts = List(post("a", "Alien", 3), post("b", "Brazil", 1))

  test("chances are proportional to reactions") {
    val chances = MovieDraw.chances(posts)
    assertEquals(chances.map(c => (c.title, c.chance)), List("Alien" -> 0.75, "Brazil" -> 0.25))
  }

  test("films without reactions get zero chance") {
    val chances = MovieDraw.chances(List(post("a", "Alien", 0), post("b", "Brazil", 0)))
    assertEquals(chances.map(_.chance), List(0.0, 0.0))
  }

  test("percent has one decimal place") {
    assertEquals(MovieDraw.chances(posts).head.percent, "75.0%")
    assertEquals(
      MovieDraw.chances(List(post("a", "A", 1), post("b", "B", 2))).head.percent,
      "66.7%"
    )
  }

  test("pick maps the point onto reactor weights") {
    val chances = MovieDraw.chances(posts)
    // Всего 4 реакции: [0, 3) — Alien, [3, 4) — Brazil.
    assertEquals(MovieDraw.pick(chances, 0.0).map(_.title), Some("Alien"))
    assertEquals(MovieDraw.pick(chances, 0.74).map(_.title), Some("Alien"))
    assertEquals(MovieDraw.pick(chances, 0.76).map(_.title), Some("Brazil"))
    assertEquals(MovieDraw.pick(chances, 0.999).map(_.title), Some("Brazil"))
  }

  test("pick never chooses a film without reactions") {
    val chances = MovieDraw.chances(List(post("a", "Empty", 0), post("b", "Brazil", 2)))
    assertEquals(MovieDraw.pick(chances, 0.0).map(_.title), Some("Brazil"))
  }

  test("pick returns nothing when nobody reacted") {
    assertEquals(MovieDraw.pick(MovieDraw.chances(Nil), 0.5), None)
    assertEquals(
      MovieDraw.pick(MovieDraw.chances(List(post("a", "A", 0))), 0.5),
      None
    )
  }

  private def by(author: String, id: String, reactions: Int) =
    MoviePost(id, id, author, author, List("tag"), reactions)

  /** Пример из обсуждения: один фильм у Ани, шесть у Бориса, три у Веры. */
  private val authorsPool = List(
    by("anya", "a1", 0),
    by("boris", "b1", 2),
    by("boris", "b2", 1),
    by("boris", "b3", 1),
    by("boris", "b4", 0),
    by("boris", "b5", 0),
    by("boris", "b6", 0),
    by("vera", "v1", 1),
    by("vera", "v2", 1),
    by("vera", "v3", 0)
  )

  private def chanceOf(chances: List[MovieChance], id: String): Double =
    chances.find(_.threadId === id).fold(-1.0)(_.chance)

  test("authors: equal share per author, then reactions + 1 per film") {
    val chances  = MovieDraw.authorChances(authorsPool, AuthorCounters.initial, 0.5)
    val expected = List(
      "a1" -> 1.0 / 3,
      "b1" -> 1.0 / 10,
      "b2" -> 1.0 / 15,
      "b4" -> 1.0 / 30,
      "v1" -> 2.0 / 15,
      "v3" -> 1.0 / 15
    )
    expected.foreach((id, p) => assertEqualsDouble(chanceOf(chances, id), p, 1e-9, id))
    assertEqualsDouble(chances.map(_.chance).sum, 1.0, 1e-9)
    assertEquals(chances.head.threadId, "a1")
  }

  test("authors: each pick in the round multiplies the author's weight by decay") {
    val soft = MovieDraw.authorChances(authorsPool, AuthorCounters(Map("boris" -> 1), 1, None), 0.5)
    assertEqualsDouble(chanceOf(soft, "a1"), 0.4, 1e-9)
    assertEqualsDouble(soft.filter(_.authorId === "boris").map(_.chance).sum, 0.2, 1e-9)

    val strict =
      MovieDraw.authorChances(authorsPool, AuthorCounters(Map("boris" -> 1), 1, None), 0.0)
    assertEqualsDouble(chanceOf(strict, "a1"), 0.5, 1e-9)
    assertEqualsDouble(strict.filter(_.authorId === "boris").map(_.chance).sum, 0.0, 1e-9)
  }

  test("pickByChance walks the cumulative chances and skips zero chances") {
    val chances = List(
      MovieChance("a", "A", "1", "u1", 0, 0.5),
      MovieChance("z", "Z", "2", "u2", 0, 0.0),
      MovieChance("b", "B", "3", "u3", 0, 0.5)
    )
    assertEquals(MovieDraw.pickByChance(chances, 0.0).map(_.threadId), Some("a"))
    assertEquals(MovieDraw.pickByChance(chances, 0.5).map(_.threadId), Some("b"))
    assertEquals(MovieDraw.pickByChance(Nil, 0.5), None)
  }

  test("pickByChance falls back to the last possible film when rounding falls short") {
    val chances =
      List(MovieChance("a", "A", "1", "u1", 0, 0.3), MovieChance("b", "B", "2", "u2", 0, 0.3))
    assertEquals(MovieDraw.pickByChance(chances, 0.9).map(_.threadId), Some("b"))
  }

  test("authors: the author of the last pick sits out the next one") {
    val chances =
      MovieDraw.authorChances(authorsPool, AuthorCounters(Map("boris" -> 1), 1, Some("boris")), 0.5)
    assertEqualsDouble(chances.filter(_.authorId === "boris").map(_.chance).sum, 0.0, 1e-9)
    assertEqualsDouble(chanceOf(chances, "a1"), 0.5, 1e-9)
  }

  test("authors: the last author is not blocked when no one else is left") {
    val alone  = authorsPool.filter(_.authorId === "boris")
    val shares =
      MovieDraw.authorShares(alone, AuthorCounters(Map("boris" -> 3), 1, Some("boris")), 0.5)
    assertEquals(shares, Map("boris" -> 1.0))
  }
