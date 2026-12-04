package poofeque.bot

import cats.syntax.eq.*
import java.util.Locale

/**
 * Фильм с шансом появления. `authorId` и `authorName` — id и username того, кто предложил фильм,
 * `chance` — шанс выпасть по стратегии розыгрыша, от 0 до 1.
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

  /** `decay` стратегии `authors` в настоящем розыгрыше и по умолчанию в прогоне. */
  val Decay: Double = 0.5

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

  /**
   * Шансы стратегии `authors`: сначала выбирается автор по [[authorShares]], потом его фильм. Фильм
   * внутри автора весит `реакции + 1`, так что фильмы без реакций тоже участвуют. Порядок — как в
   * [[chances]].
   */
  def authorChances(
      posts: List[MoviePost],
      counters: AuthorCounters,
      decay: Double
  ): List[MovieChance] =
    val shares = authorShares(posts, counters, decay)
    posts
      .groupBy(_.authorId)
      .toList
      .flatMap { (author, own) =>
        val share = shares.getOrElse(author, 0.0)
        val films = own.map(_.reactions + 1).sum
        own.map { post =>
          val chance = share * (post.reactions + 1) / films
          MovieChance(
            post.threadId,
            post.title,
            post.authorId,
            post.authorName,
            post.reactions,
            chance
          )
        }
      }
      .sortBy(c => (-c.chance, c.title))

  /**
   * Доля автора в стратегии `authors`: вес автора от суммы весов. Автор, которого в текущем круге
   * выбрали `m` раз (`counters.picks`, нет в карте — 0), весит `decay^m`. Автор последнего
   * выбранного фильма (`counters.last`) весит 0, чтобы не выпасть два раза подряд, если только он
   * не остался в пуле один.
   *
   * Доля считается одним делением, а не суммой шансов фильмов, поэтому у равных авторов доли
   * совпадают точно.
   */
  def authorShares(
      posts: List[MoviePost],
      counters: AuthorCounters,
      decay: Double
  ): Map[String, Double] =
    val authors = posts.map(_.authorId).distinct
    val blocked = counters.last.filter(_ => authors.sizeIs > 1)
    val weights = authors.map { author =>
      val weight =
        if blocked.contains(author) then 0.0
        else math.pow(decay, counters.picks.getOrElse(author, 0).toDouble)
      author -> weight
    }
    val total = weights.map(_._2).sum
    weights.map((author, w) => author -> (if total === 0.0 then 0.0 else w / total)).toMap

  /**
   * Доля автора по реакциям, как в [[chances]]: его реакции от всех реакций выборки, одним делением
   * целых чисел.
   */
  def reactionShares(posts: List[MoviePost]): Map[String, Double] =
    val total = posts.map(_.reactions).sum
    posts.groupBy(_.authorId).map { (author, own) =>
      author -> (if total === 0 then 0.0 else own.map(_.reactions).sum.toDouble / total)
    }

  /**
   * Выбор по готовым шансам, `point` из [0, 1). Фильмы с нулевым шансом не выбираются. Если из-за
   * округления сумма шансов не дотянула до `point`, берётся последний фильм с ненулевым шансом.
   */
  def pickByChance(chances: List[MovieChance], point: Double): Option[MovieChance] =
    val possible = chances.filter(_.chance > 0)
    val ends     = possible.scanLeft(0.0)(_ + _.chance).tail
    ends
      .zip(possible)
      .collectFirst { case (end, c) if point < end => c }
      .orElse(possible.lastOption)
