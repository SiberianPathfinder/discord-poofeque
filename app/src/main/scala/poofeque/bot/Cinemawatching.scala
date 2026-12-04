package poofeque.bot

/**
 * Киновочинг по стратегии `authors`: фильм выбран, его треду поставлен тег замены.
 *
 * @param tagId
 *   тег, под которым разыгрывали фильм
 * @param movie
 *   выбранный фильм
 * @param candidates
 *   все кандидаты розыгрыша с шансами, выбранный тоже
 * @param replacementTagId
 *   тег, который теперь стоит у выбранного фильма
 * @param remainingAuthors
 *   авторы, у которых после выбора остались непросмотренные фильмы на всём форуме, см.
 *   [[MovieStore.unwatched]]. По ним определяется конец круга в [[AuthorCounters]]
 */
final case class Cinemawatching(
    tagId: String,
    movie: MovieChance,
    candidates: List[MovieChance],
    replacementTagId: String,
    remainingAuthors: Set[String]
)
