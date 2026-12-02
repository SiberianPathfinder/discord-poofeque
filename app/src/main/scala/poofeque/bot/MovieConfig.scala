package poofeque.bot

/**
 * Настройки `/movie` для конкретного сервера. Задаются окружением, чтобы id сервера не жили в коде.
 *
 * @param forumId
 *   форум с фильмами (`MOVIE_FORUM_ID`), бот синхронизирует его с БД
 * @param channelId
 *   канал анонса по умолчанию (`MOVIE_CHANNEL_ID`)
 * @param replacementTagId
 *   тег, который ставится выбранному фильму по умолчанию (`MOVIE_REPLACEMENT_TAG_ID`)
 * @param pingRoleId
 *   роль, которую пингует анонс (`MOVIE_PING_ROLE_ID`)
 * @param emoji
 *   эмодзи в заголовке анонса в разметке Discord, например `<:name:id>` (`MOVIE_EMOJI`)
 * @param eventId
 *   событие сервера, на которое ссылается анонс (`MOVIE_EVENT_ID`)
 */
final case class MovieConfig(
    forumId: String,
    channelId: String,
    replacementTagId: String,
    pingRoleId: String,
    emoji: String,
    eventId: String
)
