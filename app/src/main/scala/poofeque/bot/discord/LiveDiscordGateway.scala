package poofeque.bot.discord

import cats.MonadThrow
import cats.syntax.applicative.*
import cats.syntax.applicativeError.*
import cats.syntax.eq.*
import cats.syntax.flatMap.*
import cats.syntax.functor.*
import cats.syntax.option.*
import fs2.Stream
import poofeque.discord.{
  AutocompleteRequest,
  Choice,
  CommandOption,
  ForumTag,
  ForumThread,
  Inbound,
  Interaction,
  SlashCommand
}
import poofeque.discord.gateway.DiscordGatewayClient
import poofeque.discord.rest.{
  AutocompleteChoice,
  ChannelThread,
  CommandDefinition,
  CommandOptionDefinition,
  DiscordApiError,
  DiscordRestClient,
  InteractionResponse,
  ThreadTagsUpdate
}

/**
 * Настоящая реализация [[DiscordGateway]]: вызовы приходят через Gateway, всё остальное уходит
 * через REST. Ошибка REST поднимается в `F` как [[DiscordApiError]].
 */
final class LiveDiscordGateway[F[_]: MonadThrow](
    rest: DiscordRestClient[F],
    applicationId: String,
    gateway: DiscordGatewayClient[F]
) extends DiscordGateway[F]:

  def registerCommands(guildId: String, commands: List[SlashCommand]): F[Unit] =
    rest
      .registerCommands(applicationId, guildId, commands.map(toDefinition))
      .flatMap(orRaise)
      .void

  def interactions: Stream[F, Inbound] = gateway.interactions

  def suggest(request: AutocompleteRequest, choices: List[Choice]): F[Unit] =
    rest
      .createAutocompleteResponse(
        request.id,
        request.token,
        choices.map(c => AutocompleteChoice(c.name, c.value))
      )
      .flatMap(orRaise)

  def forumTags(forumId: String): F[List[ForumTag]] =
    rest
      .channel(forumId)
      .flatMap(orRaise)
      .map(_.availableTags.map(t => ForumTag(t.id, t.name)))

  def reply(interaction: Interaction, content: String): F[Unit] =
    rest
      .createInteractionResponse(
        interaction.id,
        interaction.token,
        InteractionResponse.message(content)
      )
      .flatMap(orRaise)

  def editReply(interaction: Interaction, content: String): F[Unit] =
    rest.editOriginalResponse(applicationId, interaction.token, content).flatMap(orRaise)

  def forumThreads(guildId: String, forumId: String): F[List[ForumThread]] =
    for
      active   <- rest.activeThreads(guildId).flatMap(orRaise)
      archived <- archivedThreads(forumId, None, Nil)
      inForum = (active.threads ++ archived).filter(_.parentId.exists(_ === forumId))
    yield inForum.distinctBy(_.id).map(t => ForumThread(t.id, t.name, t.ownerId, t.appliedTags))

  def username(userId: String): F[String] =
    rest.user(userId).flatMap(orRaise).map(_.username)

  def messageReactions(channelId: String, messageId: String): F[Option[Int]] =
    rest.getMessage(channelId, messageId).flatMap {
      case Right(message) => Option(message.reactionCount).pure[F]
      case Left(DiscordApiError.Rejected(status, _)) if status === NotFound => none[Int].pure[F]
      case Left(error) => error.raiseError[F, Option[Int]]
    }

  def postMessage(channelId: String, content: String): F[Unit] =
    rest.createMessage(channelId, content).flatMap(orRaise)

  def setThreadTags(threadId: String, tagIds: List[String]): F[Unit] =
    rest.editThread(threadId, ThreadTagsUpdate(tagIds, archived = false)).flatMap(orRaise)

  /** Читает страницы архивных тредов, пока Discord сообщает, что есть ещё. */
  private def archivedThreads(
      forumId: String,
      before: Option[String],
      acc: List[ChannelThread]
  ): F[List[ChannelThread]] =
    rest.archivedThreads(forumId, before, PageSize).flatMap(orRaise).flatMap { page =>
      val all = acc ++ page.threads
      // Без времени архивации следующую страницу не запросить, поэтому читаем только эту.
      page.threads.lastOption.flatMap(_.archiveTimestamp) match
        case Some(next) if page.hasMore => archivedThreads(forumId, Some(next), all)
        case _                          => all.pure[F]
    }

  private def toDefinition(command: SlashCommand): CommandDefinition =
    CommandDefinition(
      command.name,
      command.description,
      CommandDefinition.ChatInput,
      command.options.map(toOptionDefinition)
    )

  private def toOptionDefinition(option: CommandOption): CommandOptionDefinition =
    option match
      case CommandOption.Text(name, description, suggestions, required) =>
        CommandOptionDefinition(
          name,
          description,
          CommandOptionDefinition.Text,
          required,
          None,
          Option.when(suggestions)(true)
        )
      case CommandOption.Channel(name, description, kinds, required) =>
        CommandOptionDefinition(
          name,
          description,
          CommandOptionDefinition.Channel,
          required,
          Some(kinds.map(_.code))
        )

  private def orRaise[A](result: Either[DiscordApiError, A]): F[A] =
    MonadThrow[F].fromEither(result)

  private val PageSize = 100

  /** Сообщение удалено: у поста форума так бывает, если автор стёр первое сообщение. */
  private val NotFound = 404
