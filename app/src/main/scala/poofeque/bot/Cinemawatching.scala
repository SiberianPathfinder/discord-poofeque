package poofeque.bot

/**
 * Киновочинг: фильм выбран, его треду поставлен тег замены.
 *
 * @param tagId
 *   тег, под которым разыгрывали фильм
 * @param movie
 *   выбранный фильм
 * @param candidates
 *   все кандидаты розыгрыша с шансами, выбранный тоже
 * @param replacementTagId
 *   тег, который теперь стоит у выбранного фильма
 */
final case class Cinemawatching(
    tagId: String,
    movie: MovieChance,
    candidates: List[MovieChance],
    replacementTagId: String
)
