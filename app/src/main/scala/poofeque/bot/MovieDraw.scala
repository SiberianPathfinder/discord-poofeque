package poofeque.bot

import cats.syntax.eq.*
import java.util.Locale

/**
 * Фильм с шансом появления. `authorId` и `authorName` — id и username того, кто предложил фильм,
 * `chance` — доля реакций фильма от всех реакций выборки, от 0 до 1.
 */
final case class MovieChance(
    threadId: String,
    title: String,
    authorId: String,
    authorName: String,
    reactions: Int,
    chance: Double
):

  /** Шанс в процентах с одним знаком после запятой, например `33.3%`. */
  def percent: String = "%.1f%%".formatLocal(Locale.ROOT, chance * 100)

/** Чистые функции жеребьёвки: шансы по числу реакций и выбор фильма по весам. */
object MovieDraw:

  /**
   * Шансы по числу реакций. Если никто не отреагировал, все шансы нулевые. Список сортируется по
   * убыванию шанса, при равенстве по названию.
   */
  def chances(posts: List[MoviePost]): List[MovieChance] =
    val total = posts.map(_.reactions).sum
    posts
      .map { post =>
        val chance = if total === 0 then 0.0 else post.reactions.toDouble / total
        MovieChance(
          post.threadId,
          post.title,
          post.authorId,
          post.authorName,
          post.reactions,
          chance
        )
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
