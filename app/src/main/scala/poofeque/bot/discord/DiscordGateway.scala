package poofeque.bot.discord

import fs2.Stream
import poofeque.discord.{
  AutocompleteRequest,
  Choice,
  ForumTag,
  ForumThread,
  Inbound,
  Interaction,
  SlashCommand
}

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

  /** Username пользователя: уникальный логин, а не ник на сервере. */
  def username(userId: String): F[String]

  /** Сумма реакций на сообщение по всем эмодзи, боты учитываются. `None`, если сообщения нет. */
  def messageReactions(channelId: String, messageId: String): F[Option[Int]]

  /** Публикует сообщение в канале. */
  def postMessage(channelId: String, content: String): F[Unit]

  /**
   * Заменяет теги треда форума на `tagIds`. Архивный тред при этом разархивируется. Нужны владение
   * тредом или MANAGE_THREADS.
   */
  def setThreadTags(threadId: String, tagIds: List[String]): F[Unit]
