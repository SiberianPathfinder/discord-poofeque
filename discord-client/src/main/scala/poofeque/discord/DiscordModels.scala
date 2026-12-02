package poofeque.discord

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

/**
 * Тред форума: пост с названием, автором и применёнными тегами. `id` совпадает с id первого
 * сообщения, `ownerId` — id автора поста.
 */
final case class ForumThread(id: String, name: String, ownerId: String, appliedTags: List[String])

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
