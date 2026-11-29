package poofeque.bot

import munit.FunSuite
import poofeque.discord.ForumThread

class MovieDrawSuite extends FunSuite:

  private def thread(id: String, name: String) = ForumThread(id, name, List("tag"))

  private val counted = List(thread("a", "Alien") -> 3, thread("b", "Brazil") -> 1)

  test("chances are proportional to reactions") {
    val chances = MovieDraw.chances(counted)
    assertEquals(chances.map(c => (c.title, c.chance)), List("Alien" -> 0.75, "Brazil" -> 0.25))
  }

  test("films without reactions get zero chance") {
    val chances = MovieDraw.chances(List(thread("a", "Alien") -> 0, thread("b", "Brazil") -> 0))
    assertEquals(chances.map(_.chance), List(0.0, 0.0))
  }

  test("percent has one decimal place") {
    assertEquals(MovieDraw.chances(counted).head.percent, "75.0%")
    assertEquals(
      MovieDraw.chances(List(thread("a", "A") -> 1, thread("b", "B") -> 2)).head.percent,
      "66.7%"
    )
  }

  test("pick maps the point onto reactor weights") {
    val chances = MovieDraw.chances(counted)
    // Всего 4 реакции: [0, 3) — Alien, [3, 4) — Brazil.
    assertEquals(MovieDraw.pick(chances, 0.0).map(_.title), Some("Alien"))
    assertEquals(MovieDraw.pick(chances, 0.74).map(_.title), Some("Alien"))
    assertEquals(MovieDraw.pick(chances, 0.76).map(_.title), Some("Brazil"))
    assertEquals(MovieDraw.pick(chances, 0.999).map(_.title), Some("Brazil"))
  }

  test("pick never chooses a film without reactions") {
    val chances = MovieDraw.chances(List(thread("a", "Empty") -> 0, thread("b", "Brazil") -> 2))
    assertEquals(MovieDraw.pick(chances, 0.0).map(_.title), Some("Brazil"))
  }

  test("pick returns nothing when nobody reacted") {
    assertEquals(MovieDraw.pick(MovieDraw.chances(Nil), 0.5), None)
    assertEquals(
      MovieDraw.pick(MovieDraw.chances(List(thread("a", "A") -> 0)), 0.5),
      None
    )
  }
