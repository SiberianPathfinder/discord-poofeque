package poofeque.discord.rest

import io.circe.generic.semiauto.{deriveCodec, deriveDecoder, deriveEncoder}
import io.circe.syntax.*
import io.circe.{Codec, Decoder, Encoder, JsonObject}
import sttp.tapir.Schema

/**
 * Опция в определении команды. `channel_types` нужен только для опций-каналов, `autocomplete` — для
 * опций с подсказками; для остальных поля не отправляются.
 */
final case class CommandOptionDefinition(
    name: String,
    description: String,
    `type`: Int,
    required: Boolean,
    channel_types: Option[List[Int]],
    autocomplete: Option[Boolean] = None
)

object CommandOptionDefinition:

  /** Тип `STRING`: текстовое значение. */
  val Text: Int = 3

  /** Тип `CHANNEL`: выбор канала. */
  val Channel: Int = 7

  given Codec.AsObject[CommandOptionDefinition] = Codec.AsObject.from(
    deriveDecoder[CommandOptionDefinition],
    deriveEncoder[CommandOptionDefinition].mapJsonObject(_.filter(!_._2.isNull))
  )
  given Schema[CommandOptionDefinition] = Schema.derived

/** Определение команды для регистрации (`POST`-тело bulk overwrite). */
final case class CommandDefinition(
    name: String,
    description: String,
    `type`: Int,
    options: List[CommandOptionDefinition] = Nil
)

object CommandDefinition:

  /** Тип `CHAT_INPUT`, обычная slash-команда. */
  val ChatInput: Int = 1

  given Codec.AsObject[CommandDefinition] = deriveCodec
  given Schema[CommandDefinition]         = Schema.derived

/** Команда, которую Discord вернул после регистрации. */
final case class RegisteredCommand(id: String, name: String)

object RegisteredCommand:
  given Codec.AsObject[RegisteredCommand] = deriveCodec
  given Schema[RegisteredCommand]         = Schema.derived

/** Содержимое ответа на interaction. */
final case class InteractionCallbackData(content: String)

object InteractionCallbackData:
  given Codec.AsObject[InteractionCallbackData] = deriveCodec
  given Schema[InteractionCallbackData]         = Schema.derived

/**
 * Ответ на interaction. `type` — тип callback'а Discord.
 *
 * Для текстового ответа `type` = 4 (`CHANNEL_MESSAGE_WITH_SOURCE`). Используйте [[message]].
 */
final case class InteractionResponse(`type`: Int, data: InteractionCallbackData)

object InteractionResponse:

  /** Тип `CHANNEL_MESSAGE_WITH_SOURCE`: сообщение от бота в канале. */
  val ChannelMessageWithSource: Int = 4

  def message(content: String): InteractionResponse =
    InteractionResponse(ChannelMessageWithSource, InteractionCallbackData(content))

  given Codec.AsObject[InteractionResponse] = deriveCodec
  given Schema[InteractionResponse]         = Schema.derived

/** Вариант подсказки в ответе на автодополнение. */
final case class AutocompleteChoice(name: String, value: String)

object AutocompleteChoice:
  given Codec.AsObject[AutocompleteChoice] = deriveCodec
  given Schema[AutocompleteChoice]         = Schema.derived

/** Данные ответа на автодополнение: варианты. */
final case class AutocompleteData(choices: List[AutocompleteChoice])

object AutocompleteData:
  given Codec.AsObject[AutocompleteData] = deriveCodec
  given Schema[AutocompleteData]         = Schema.derived

/** Ответ на запрос автодополнения. `type` = 8 (`APPLICATION_COMMAND_AUTOCOMPLETE_RESULT`). */
final case class AutocompleteResponse(`type`: Int, data: AutocompleteData)

object AutocompleteResponse:

  /** Тип `APPLICATION_COMMAND_AUTOCOMPLETE_RESULT`. */
  val Result: Int = 8

  def of(choices: List[AutocompleteChoice]): AutocompleteResponse =
    AutocompleteResponse(Result, AutocompleteData(choices))

  given Codec.AsObject[AutocompleteResponse] = deriveCodec
  given Schema[AutocompleteResponse]         = Schema.derived

/** Текст сообщения для создания или правки. */
final case class MessageContent(content: String)

object MessageContent:
  given Codec.AsObject[MessageContent] = deriveCodec
  given Schema[MessageContent]         = Schema.derived

/** Тред из ответа списков тредов. `archiveTimestamp` нужен для постраничного чтения архива. */
final case class ChannelThread(
    id: String,
    parentId: Option[String],
    name: String,
    ownerId: String,
    appliedTags: List[String],
    archiveTimestamp: Option[String]
)

object ChannelThread:

  given Decoder[ChannelThread] = Decoder.instance { c =>
    for
      id       <- c.get[String]("id")
      parentId <- c.get[Option[String]]("parent_id")
      name     <- c.get[String]("name")
      owner    <- c.get[String]("owner_id")
      tags     <- c.get[Option[List[String]]]("applied_tags")
      archived <- c.downField("thread_metadata").get[Option[String]]("archive_timestamp")
    yield ChannelThread(id, parentId, name, owner, tags.getOrElse(Nil), archived)
  }

/** Ответ списка тредов: сами треды и признак, что есть ещё страницы. */
final case class ThreadListing(threads: List[ChannelThread], hasMore: Boolean)

object ThreadListing:

  given Decoder[ThreadListing] = Decoder.instance { c =>
    for
      threads <- c.get[List[ChannelThread]]("threads")
      hasMore <- c.get[Option[Boolean]]("has_more")
    yield ThreadListing(threads, hasMore.getOrElse(false))
  }

/** Пользователь Discord. `username` — уникальный логин, а не ник на сервере. */
final case class DiscordUser(id: String, username: String)

object DiscordUser:
  given Decoder[DiscordUser] = deriveDecoder

/** Сообщение с реакциями. `reactionCount` — сумма `count` по всем эмодзи. */
final case class DiscordMessage(id: String, reactionCount: Int)

object DiscordMessage:

  given Decoder[DiscordMessage] = Decoder.instance { c =>
    for
      id        <- c.get[String]("id")
      reactions <- c.get[Option[List[ReactionCount]]]("reactions")
    yield DiscordMessage(id, reactions.getOrElse(Nil).map(_.count).sum)
  }

/** Реакции одного эмодзи. */
final case class ReactionCount(count: Int)

object ReactionCount:

  given Decoder[ReactionCount] = deriveDecoder

/** Тег форума из `available_tags` канала. */
final case class ChannelTag(id: String, name: String)

object ChannelTag:
  given Decoder[ChannelTag] = deriveDecoder

/**
 * Правка треда: `PATCH /channels/{thread}`. `archived = false` разархивирует тред, иначе Discord
 * отклонит правку архивного треда.
 */
final case class ThreadTagsUpdate(appliedTags: List[String], archived: Boolean)

object ThreadTagsUpdate:

  given Encoder.AsObject[ThreadTagsUpdate] = Encoder.AsObject.instance { update =>
    JsonObject(
      "applied_tags" -> update.appliedTags.asJson,
      "archived"     -> update.archived.asJson
    )
  }

  given Decoder[ThreadTagsUpdate] =
    Decoder.forProduct2("applied_tags", "archived")(ThreadTagsUpdate.apply)

  given Schema[ThreadTagsUpdate] = Schema.derived

/** Канал. Теги есть только у форумов, для остальных список пуст. */
final case class ChannelInfo(availableTags: List[ChannelTag])

object ChannelInfo:

  given Decoder[ChannelInfo] = Decoder.instance { c =>
    c.get[Option[List[ChannelTag]]]("available_tags").map(tags => ChannelInfo(tags.getOrElse(Nil)))
  }
