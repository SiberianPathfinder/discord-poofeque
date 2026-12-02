package poofeque.discord.rest

import sttp.model.StatusCode
import sttp.tapir.*
import sttp.tapir.json.circe.*

/**
 * Описания REST-эндпоинтов Discord API v10. Сами эндпоинты не выполняют запросов, их вызывает
 * [[DiscordRestClient]].
 *
 * Ошибка эндпоинта — статус и тело ответа. Сетевые ошибки и сбои декодирования к ним не относятся.
 *
 * Эндпоинты, которые возвращают данные, отдают тело строкой: его разбирает клиент, потому что
 * форматы ответов Discord проще описать декодерами, чем схемами tapir.
 */
object DiscordEndpoints:

  val baseUrl: String = "https://discord.com/api/v10"

  private val guildCommandsPath =
    "applications" / path[String]("applicationId") / "guilds" / path[String]("guildId") / "commands"

  private val interactionCallbackPath =
    "interactions" / path[String]("interactionId") / path[String]("interactionToken") / "callback"

  private val originalResponsePath =
    "webhooks" / path[String]("applicationId") / path[String]("interactionToken") / "messages" /
      "@original"

  private val channelMessagesPath = "channels" / path[String]("channelId") / "messages"

  /** Bulk overwrite команд гильдии: `PUT /applications/{app}/guilds/{guild}/commands`. */
  val registerCommands =
    endpoint.put
      .in(guildCommandsPath)
      .in(header[String]("Authorization"))
      .in(jsonBody[List[CommandDefinition]])
      .out(jsonBody[List[RegisteredCommand]])
      .errorOut(statusCode.and(stringBody))

  /**
   * Ответ на interaction: `POST /interactions/{id}/{token}/callback`. Авторизация не нужна, токен
   * interaction уже в пути.
   */
  val createInteractionResponse =
    endpoint.post
      .in(interactionCallbackPath)
      .in(jsonBody[InteractionResponse])
      .out(statusCode(StatusCode.NoContent))
      .errorOut(statusCode.and(stringBody))

  /**
   * Ответ с подсказками на запрос автодополнения: тот же `callback`, тип 8 и список `choices`.
   */
  val createAutocompleteResponse =
    endpoint.post
      .in(interactionCallbackPath)
      .in(jsonBody[AutocompleteResponse])
      .out(statusCode(StatusCode.NoContent))
      .errorOut(statusCode.and(stringBody))

  /** Правка исходного ответа на interaction: `PATCH /webhooks/{app}/{token}/messages/@original`. */
  val editOriginalResponse =
    endpoint.patch
      .in(originalResponsePath)
      .in(jsonBody[MessageContent])
      .out(stringBody)
      .errorOut(statusCode.and(stringBody))

  /** Канал: `GET /channels/{channel}`. У форума в ответе есть `available_tags`. */
  val channel =
    endpoint.get
      .in("channels" / path[String]("channelId"))
      .in(header[String]("Authorization"))
      .out(stringBody)
      .errorOut(statusCode.and(stringBody))

  /** Активные треды гильдии: `GET /guilds/{guild}/threads/active`. */
  val activeThreads =
    endpoint.get
      .in("guilds" / path[String]("guildId") / "threads" / "active")
      .in(header[String]("Authorization"))
      .out(stringBody)
      .errorOut(statusCode.and(stringBody))

  /** Публичные архивные треды форума: `GET /channels/{forum}/threads/archived/public`. */
  val archivedThreads =
    endpoint.get
      .in("channels" / path[String]("forumId") / "threads" / "archived" / "public")
      .in(query[Option[String]]("before"))
      .in(query[Int]("limit"))
      .in(header[String]("Authorization"))
      .out(stringBody)
      .errorOut(statusCode.and(stringBody))

  /** Правка треда: `PATCH /channels/{thread}` с новыми тегами и флагом архива. */
  val editThread =
    endpoint.patch
      .in("channels" / path[String]("threadId"))
      .in(header[String]("Authorization"))
      .in(jsonBody[ThreadTagsUpdate])
      .out(stringBody)
      .errorOut(statusCode.and(stringBody))

  /** Пользователь: `GET /users/{user}`. Отвечает и на тех, кто не состоит в гильдиях бота. */
  val user =
    endpoint.get
      .in("users" / path[String]("userId"))
      .in(header[String]("Authorization"))
      .out(stringBody)
      .errorOut(statusCode.and(stringBody))

  /** Одно сообщение: `GET /channels/{channel}/messages/{message}`. */
  val getMessage =
    endpoint.get
      .in(channelMessagesPath / path[String]("messageId"))
      .in(header[String]("Authorization"))
      .out(stringBody)
      .errorOut(statusCode.and(stringBody))

  /** Сообщение в канале: `POST /channels/{channel}/messages`. */
  val createMessage =
    endpoint.post
      .in(channelMessagesPath)
      .in(header[String]("Authorization"))
      .in(jsonBody[MessageContent])
      .out(stringBody)
      .errorOut(statusCode.and(stringBody))
