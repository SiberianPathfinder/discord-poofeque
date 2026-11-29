package poofeque.discord

import fs2.Stream

/** Тип канала, который можно выбрать в опции команды. Код совпадает с `ChannelType` Discord. */
enum ChannelKind(val code: Int):
  case Text         extends ChannelKind(0)
  case Announcement extends ChannelKind(5)
  case Forum        extends ChannelKind(15)

/** Опция slash-команды. Все опции обязательны. */
sealed trait CommandOption:
  def name: String
  def description: String

object CommandOption:

  /**
   * Текстовое значение. С `suggestions` Discord запрашивает у бота подсказки при вводе, см.
   * [[Inbound.Suggest]]. Необязательная опция (`required = false`) может не прийти во вызове.
   */
  final case class Text(
      name: String,
      description: String,
      suggestions: Boolean = false,
      required: Boolean = true
  ) extends CommandOption

  /** Канал из списка допустимых типов. В Discord это выбор канала из списка, а не текст. */
  final case class Channel(
      name: String,
      description: String,
      kinds: List[ChannelKind],
      required: Boolean = true
  ) extends CommandOption

/** Команда, которую бот регистрирует в Discord. */
final case class SlashCommand(
    name: String,
    description: String,
    options: List[CommandOption] = Nil
)

/**
 * Вызов slash-команды. `token` нужен для ответа. `options` — значения опций по имени: для текста и
 * каналов Discord присылает строку (для канала — его id).
 */
final case class Interaction(
    id: String,
    token: String,
    guildId: Option[String],
    commandName: String,
    options: Map[String, String] = Map.empty
)

/** Тред форума: пост с названием и применёнными тегами. `id` совпадает с id первого сообщения. */
final case class ForumThread(id: String, name: String, appliedTags: List[String])

/** Тег форума: `id` попадает в опцию команды, `name` видит пользователь. */
final case class ForumTag(id: String, name: String)

/** Вариант подсказки. Discord принимает до 25 вариантов на один запрос. */
final case class Choice(name: String, value: String)

/**
 * Запрос подсказок: пользователь печатает в опции `focusedOption`, текст уже введён в `typed`.
 * `options` — остальные опции вызова по имени, в том числе уже выбранные.
 */
final case class AutocompleteRequest(
    id: String,
    token: String,
    guildId: Option[String],
    commandName: String,
    focusedOption: String,
    typed: String,
    options: Map[String, String] = Map.empty
)

/** Входящее событие Discord: вызов команды или запрос подсказок. */
enum Inbound:
  case Command(interaction: Interaction)
  case Suggest(request: AutocompleteRequest)

/**
 * Граница между логикой бота и Discord.
 *
 * Реализации: настоящий клиент (Gateway + REST) и фейк для тестов. Бот работает только с этим
 * трейтом, так что тестовый сервер и прод отличаются лишь конфигом.
 */
trait DiscordGateway[F[_]]:

  /** Регистрирует команды в гильдии. Глобальных команд бот не создаёт. */
  def registerCommands(guildId: String, commands: List[SlashCommand]): F[Unit]

  /** Поток вызовов slash-команд и запросов подсказок. */
  def interactions: Stream[F, Inbound]

  /**
   * Отвечает на запрос подсказок. Discord ждёт ответ несколько секунд, иначе подсказок не будет.
   */
  def suggest(request: AutocompleteRequest, choices: List[Choice]): F[Unit]

  /** Теги форума, по которым пользователь выбирает фильм. */
  def forumTags(forumId: String): F[List[ForumTag]]

  /** Отвечает на вызов текстовым сообщением. */
  def reply(interaction: Interaction, content: String): F[Unit]

  /** Заменяет текст ответа на вызов, который уже отправлен через [[reply]]. */
  def editReply(interaction: Interaction, content: String): F[Unit]

  /** Треды форума, активные и архивные. */
  def forumThreads(guildId: String, forumId: String): F[List[ForumThread]]

  /** Сумма реакций на сообщение по всем эмодзи, боты учитываются. */
  def messageReactions(channelId: String, messageId: String): F[Int]

  /** Публикует сообщение в канале. */
  def postMessage(channelId: String, content: String): F[Unit]

  /**
   * Заменяет теги треда форума на `tagIds`. Архивный тред при этом разархивируется. Нужны владение
   * тредом или MANAGE_THREADS.
   */
  def setThreadTags(threadId: String, tagIds: List[String]): F[Unit]
