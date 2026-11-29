package poofeque.bot

import cats.syntax.eq.*
import java.util.Locale
import poofeque.discord.ForumThread

/**
 * Фильм с шансом появления. `chance` — доля реакций фильма от всех реакций выборки, от 0 до 1.
 */
final case class MovieChance(threadId: String, title: String, reactions: Int, chance: Double):

  /** Шанс в процентах с одним знаком после запятой, например `33.3%`. */
  def percent: String = "%.1f%%".formatLocal(Locale.ROOT, chance * 100)

/** Чистые функции жеребьёвки: шансы по числу реакций и выбор фильма по весам. */
object MovieDraw:

  /**
   * Шансы по числу реакций. Если никто не отреагировал, все шансы нулевые. Список сортируется по
   * убыванию шанса, при равенстве по названию.
   */
  def chances(counted: List[(ForumThread, Int)]): List[MovieChance] =
    val total = counted.map(_._2).sum
    counted
      .map { case (thread, reactions) =>
        val chance = if total === 0 then 0.0 else reactions.toDouble / total
        MovieChance(thread.id, thread.name, reactions, chance)
      }
      .sortBy(c => (-c.chance, c.title))

  /**
   * Выбор фильма с весом, равным числу реакций. `point` — число из [0, 1). Фильмы без реакций не
   * выбираются. Если реакций нет вообще, результат пуст.
   */
  def pick(chances: List[MovieChance], point: Double): Option[MovieChance] =
    val total  = chances.map(_.reactions).sum
    val target = (point * total).toInt
    val ends   = chances.scanLeft(0)(_ + _.reactions).tail
    ends.zip(chances).find { case (end, _) => target < end }.map(_._2)
