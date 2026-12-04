package poofeque.bot

import cats.data.State
import cats.syntax.eq.*

/** Стратегия выборки в тестовом прогоне. */
enum TrialStrategy:

  /** Прежний розыгрыш: шанс пропорционален реакциям, фильмы без реакций не выбираются. */
  case Simple

  /**
   * Сначала автор, потом его фильм с весом `реакции + 1`. Автор, которого в текущем круге выбрали
   * `m` раз, весит `decay^m`, `decay` от 0 до 1. Один автор не выбирается два раза подряд, если
   * остались другие.
   */
  case Authors(decay: Double)

/**
 * Автор в прогоне.
 *
 * @param picks
 *   сколько раз автора выбрали в текущем круге
 * @param chance
 *   шанс, что выбранный фильм окажется его. Равен сумме шансов его фильмов, но считается одним
 *   делением, без накопленной погрешности
 */
final case class AuthorChance(authorId: String, authorName: String, picks: Int, chance: Double)

/**
 * Состояние прогона.
 *
 * @param pool
 *   фильмы, которые ещё не выбраны
 * @param counters
 *   счётчики авторов, как у настоящего розыгрыша. Круг заканчивается, когда выбран каждый автор, у
 *   которого остались фильмы
 */
final case class TrialState(
    strategy: TrialStrategy,
    pool: List[MoviePost],
    counters: AuthorCounters
)

object TrialState:

  /** Только что загруженный пул: первый круг, никого не выбирали. */
  def loaded(strategy: TrialStrategy, pool: List[MoviePost]): TrialState =
    TrialState(strategy, pool, AuthorCounters.initial)

  val empty: TrialState = loaded(TrialStrategy.Simple, Nil)

/**
 * Выбор в тестовом прогоне. Всё, кроме `movie`, — на момент перед выбором.
 *
 * @param movie
 *   выбранный фильм; пуст, если выбрать не из чего
 * @param candidates
 *   пул с шансами, выбранный фильм тоже
 * @param authors
 *   авторы пула со счётчиками и шансами
 */
final case class TrialPick(
    movie: Option[MovieChance],
    candidates: List[MovieChance],
    authors: List[AuthorChance],
    round: Int
)

/**
 * Тестовый прогон киновочинга как стейт-машина: шаг — `state => (state', выбор)`. Шансы считаются
 * по текущему состоянию функциями [[MovieDraw]].
 */
object MovieTrial:

  /** Шансы фильмов пула по стратегии прогона. */
  def chances(state: TrialState): List[MovieChance] = state.strategy match
    case TrialStrategy.Simple         => MovieDraw.chances(state.pool)
    case TrialStrategy.Authors(decay) =>
      MovieDraw.authorChances(state.pool, state.counters, decay)

  /** Авторы пула по убыванию шанса, при равенстве — по имени. */
  def authors(state: TrialState): List[AuthorChance] =
    val shares = state.strategy match
      case TrialStrategy.Simple         => MovieDraw.reactionShares(state.pool)
      case TrialStrategy.Authors(decay) =>
        MovieDraw.authorShares(state.pool, state.counters, decay)
    state.pool
      .map(p => p.authorId -> p.authorName)
      .distinct
      .map { (id, name) =>
        AuthorChance(id, name, state.counters.picks.getOrElse(id, 0), shares.getOrElse(id, 0.0))
      }
      .sortBy(a => (-a.chance, a.authorName))

  /**
   * Разыгрывает фильм, убирает его из пула и увеличивает счётчик автора. `point` — число из [0, 1).
   * Если выбрать не из чего, состояние не меняется.
   */
  def pick(point: Double): State[TrialState, TrialPick] = State { state =>
    val candidates = chances(state)
    val movie      = state.strategy match
      case TrialStrategy.Simple     => MovieDraw.pick(candidates, point)
      case TrialStrategy.Authors(_) => MovieDraw.pickByChance(candidates, point)
    val picked = TrialPick(movie, candidates, authors(state), state.counters.round)
    (movie.fold(state)(after(state, _)), picked)
  }

  /** Выбранный фильм уходит из пула, счётчики двигаются по [[AuthorCounters.after]]. */
  private def after(state: TrialState, movie: MovieChance): TrialState =
    val pool      = state.pool.filterNot(_.threadId === movie.threadId)
    val remaining = pool.map(_.authorId).toSet
    state.copy(pool = pool, counters = state.counters.after(AuthorPick(movie.authorId, remaining)))
