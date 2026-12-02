package poofeque.bot

import cats.syntax.eq.*
import cats.syntax.traverse.*
import munit.FunSuite

class MovieTrialSuite extends FunSuite:

  private val alien  = MoviePost("1", "Alien", "701", "user701", Nil, 3)
  private val brazil = MoviePost("3", "Brazil", "703", "user703", Nil, 1)
  private val heat   = MoviePost("4", "Heat", "704", "user704", Nil, 0)

  test("pick removes the chosen film and returns the chances before the pick") {
    val (pool, picked) = MovieTrial.pick(0.9).run(List(alien, brazil)).value
    val chances        = MovieDraw.chances(List(alien, brazil))
    assertEquals(picked, TrialPick(chances.find(_.threadId === "3"), chances))
    assertEquals(pool, List(alien))
  }

  test("chances are recalculated for the rest of the pool") {
    val picks = List.fill(3)(MovieTrial.pick(0.0)).sequence.runA(List(alien, brazil)).value
    assertEquals(picks.map(_.movie.map(_.title)), List(Some("Alien"), Some("Brazil"), None))
    assertEquals(picks(1).candidates.map(_.chance), List(1.0))
    assertEquals(picks(2).candidates, Nil)
  }

  test("films without reactions are never picked and stay in the pool") {
    val (pool, picked) = MovieTrial.pick(0.5).run(List(heat)).value
    assertEquals(picked, TrialPick(None, MovieDraw.chances(List(heat))))
    assertEquals(pool, List(heat))
  }
