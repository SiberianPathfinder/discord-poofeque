package poofeque.bot

import cats.data.State
import cats.syntax.eq.*

/** Стратегия выборки в тестовом прогоне. */
enum TrialStrategy:

  /** Как настоящий розыгрыш: шанс пропорционален реакциям, фильмы без реакций не выбираются. */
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
 * @param picks
 *   сколько раз выбран каждый автор в текущем круге; авторов, которых не выбирали, в карте нет
 * @param round
 *   номер круга, с 1. Круг заканчивается, когда выбран каждый автор, у которого остались фильмы
 * @param last
 *   автор последнего выбранного фильма, через границу круга тоже
 */
final case class TrialState(
    strategy: TrialStrategy,
    pool: List[MoviePost],
    picks: Map[String, Int],
    round: Int,
    last: Option[String]
)

object TrialState:

  /** Только что загруженный пул: первый круг, никого не выбирали. */
  def loaded(strategy: TrialStrategy, pool: List[MoviePost]): TrialState =
    TrialState(strategy, pool, Map.empty, 1, None)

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
      MovieDraw.authorChances(state.pool, state.picks, decay, state.last)

  /** Авторы пула по убыванию шанса, при равенстве — по имени. */
  def authors(state: TrialState): List[AuthorChance] =
    val shares = state.strategy match
      case TrialStrategy.Simple         => MovieDraw.reactionShares(state.pool)
      case TrialStrategy.Authors(decay) =>
        MovieDraw.authorShares(state.pool, state.picks, decay, state.last)
    state.pool
      .map(p => p.authorId -> p.authorName)
      .distinct
      .map { (id, name) =>
        AuthorChance(id, name, state.picks.getOrElse(id, 0), shares.getOrElse(id, 0.0))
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
    val picked = TrialPick(movie, candidates, authors(state), state.round)
    (movie.fold(state)(after(state, _)), picked)
  }

  /**
   * Автор выбранного фильма запоминается как последний. Счётчики хранятся только для авторов, у
   * которых остались фильмы. Когда каждый из них выбран в этом круге, счётчики обнуляются и
   * начинается следующий круг.
   */
  private def after(state: TrialState, movie: MovieChance): TrialState =
    val pool      = state.pool.filterNot(_.threadId === movie.threadId)
    val remaining = pool.map(_.authorId).toSet
    val picks     = state.picks
      .updatedWith(movie.authorId)(m => Some(m.getOrElse(0) + 1))
      .filter((author, _) => remaining.contains(author))
    val last = Some(movie.authorId)
    if remaining.nonEmpty && remaining.forall(picks.contains) then
      state.copy(pool = pool, picks = Map.empty, round = state.round + 1, last = last)
    else state.copy(pool = pool, picks = picks, last = last)
