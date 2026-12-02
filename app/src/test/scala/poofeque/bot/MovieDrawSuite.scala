package poofeque.bot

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
