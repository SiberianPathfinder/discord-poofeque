package poofeque.bot

import cats.data.State
import cats.syntax.eq.*

/**
 * Выбор в тестовом прогоне.
 *
 * @param movie
 *   выбранный фильм; пуст, если в пуле нет фильмов с реакциями
 * @param candidates
 *   пул перед выбором с шансами, выбранный фильм тоже
 */
final case class TrialPick(movie: Option[MovieChance], candidates: List[MovieChance])

/**
 * Тестовый прогон киновочинга как стейт-машина. Состояние — пул фильмов, которые ещё не выбраны,
 * шаг — `pool => (pool', выбор)`. Шансы считаются по текущему пулу тем же [[MovieDraw]], что и в
 * настоящем розыгрыше.
 */
object MovieTrial:

  /** Фильмы, которые ещё не выбраны. */
  type Pool = List[MoviePost]

  /**
   * Разыгрывает фильм среди пула и убирает его оттуда. `point` — число из [0, 1), как в
   * [[MovieDraw.pick]]. Если выбрать не из чего, пул не меняется.
   */
  def pick(point: Double): State[Pool, TrialPick] = State { pool =>
    val chances = MovieDraw.chances(pool)
    val movie   = MovieDraw.pick(chances, point)
    val rest    = movie.fold(pool)(m => pool.filterNot(_.threadId === m.threadId))
    (rest, TrialPick(movie, chances))
  }
