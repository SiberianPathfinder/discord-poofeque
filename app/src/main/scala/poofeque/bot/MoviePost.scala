package poofeque.bot

/**
 * Пост форума с фильмом, как его хранит БД после синхронизации.
 *
 * @param threadId
 *   id треда, он же id первого сообщения поста
 * @param title
 *   название поста
 * @param authorId
 *   id автора поста
 * @param tagIds
 *   теги поста
 * @param reactions
 *   сумма реакций на первое сообщение
 */
final case class MoviePost(
    threadId: String,
    title: String,
    authorId: String,
    tagIds: List[String],
    reactions: Int
)
