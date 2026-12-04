package poofeque.bot

/**
 * Выбор автора в истории розыгрышей по стратегии `authors`.
 *
 * @param authorId
 *   автор выбранного фильма
 * @param remaining
 *   авторы, у которых после выбора остались фильмы: в настоящем розыгрыше — непросмотренные на всём
 *   форуме, в тестовом прогоне — в его пуле
 */
final case class AuthorPick(authorId: String, remaining: Set[String])

/**
 * Счётчики стратегии `authors`. Теги в них не участвуют: розыгрыш под любым тегом двигает те же
 * счётчики, а конец круга определяется по авторам всего форума.
 *
 * @param picks
 *   сколько раз выбран каждый автор в текущем круге; авторов, которых не выбирали, в карте нет.
 *   Счётчик автора остаётся, даже если у него кончились фильмы
 * @param round
 *   номер круга, с 1
 * @param last
 *   автор последнего выбранного фильма, через границу круга тоже
 */
final case class AuthorCounters(picks: Map[String, Int], round: Int, last: Option[String]):

  /**
   * Счётчики после выбора. Круг заканчивается, когда в нём выбран каждый автор из `remaining`:
   * тогда счётчики всех авторов обнуляются.
   */
  def after(pick: AuthorPick): AuthorCounters =
    val next = picks.updatedWith(pick.authorId)(m => Some(m.getOrElse(0) + 1))
    val last = Some(pick.authorId)
    if pick.remaining.nonEmpty && pick.remaining.forall(next.contains) then
      AuthorCounters(Map.empty, round + 1, last)
    else AuthorCounters(next, round, last)

object AuthorCounters:

  /** Первый круг, никого не выбирали. */
  val initial: AuthorCounters = AuthorCounters(Map.empty, 1, None)

  /** Счётчики после всех выборов `history`, от старых к новым. */
  def replay(history: List[AuthorPick]): AuthorCounters =
    history.foldLeft(initial)(_.after(_))
