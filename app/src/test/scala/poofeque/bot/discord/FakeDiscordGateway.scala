package poofeque.bot.discord

import cats.effect.IO
import cats.effect.kernel.Ref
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
import poofeque.discord.rest.DiscordApiError

/**
 * Фейк для тестов: отдаёт заданные вызовы и запросы подсказок, записывает регистрации и ответы.
 * Треды, реакции и теги берутся из переданных значений, посты записываются. Сообщения нет, если для
 * него не задано число реакций. Username пользователя — `user<id>`.
 */
final class FakeDiscordGateway private (
    input: List[Interaction],
    requests: List[AutocompleteRequest],
    threads: List[ForumThread],
    reactions: Map[String, Int],
    tags: List[ForumTag],
    failTagEdits: Boolean,
    val registrations: Ref[IO, List[(String, List[SlashCommand])]],
    val replies: Ref[IO, List[(Interaction, String)]],
    val edits: Ref[IO, List[(Interaction, String)]],
    val posts: Ref[IO, List[(String, String)]],
    val suggestions: Ref[IO, List[(AutocompleteRequest, List[Choice])]],
    val tagEdits: Ref[IO, List[(String, List[String])]],
    val usernameLookups: Ref[IO, List[String]]
) extends DiscordGateway[IO]:

  def registerCommands(guildId: String, commands: List[SlashCommand]): IO[Unit] =
    registrations.update(_ :+ (guildId -> commands))

  def interactions: Stream[IO, Inbound] =
    Stream
      .emits(input.map(Inbound.Command(_)) ++ requests.map(Inbound.Suggest(_)))
      .covary[IO]

  def suggest(request: AutocompleteRequest, choices: List[Choice]): IO[Unit] =
    suggestions.update(_ :+ (request -> choices))

  def forumTags(forumId: String): IO[List[ForumTag]] =
    IO.pure(tags)

  def reply(interaction: Interaction, content: String): IO[Unit] =
    replies.update(_ :+ (interaction -> content))

  def editReply(interaction: Interaction, content: String): IO[Unit] =
    edits.update(_ :+ (interaction -> content))

  def forumThreads(guildId: String, forumId: String): IO[List[ForumThread]] =
    IO.pure(threads)

  def username(userId: String): IO[String] =
    usernameLookups.update(_ :+ userId).as(s"user$userId")

  def messageReactions(channelId: String, messageId: String): IO[Option[Int]] =
    IO.pure(reactions.get(messageId))

  def postMessage(channelId: String, content: String): IO[Unit] =
    posts.update(_ :+ (channelId -> content))

  def setThreadTags(threadId: String, tagIds: List[String]): IO[Unit] =
    IO.raiseWhen(failTagEdits)(DiscordApiError.Rejected(403, "Missing Permissions")) >>
      tagEdits.update(_ :+ (threadId -> tagIds))

object FakeDiscordGateway:

  def create(
      input: List[Interaction],
      threads: List[ForumThread] = Nil,
      reactions: Map[String, Int] = Map.empty,
      tags: List[ForumTag] = Nil,
      requests: List[AutocompleteRequest] = Nil,
      failTagEdits: Boolean = false
  ): IO[FakeDiscordGateway] =
    for
      regs  <- Ref.of[IO, List[(String, List[SlashCommand])]](Nil)
      reps  <- Ref.of[IO, List[(Interaction, String)]](Nil)
      eds   <- Ref.of[IO, List[(Interaction, String)]](Nil)
      posts <- Ref.of[IO, List[(String, String)]](Nil)
      sugg  <- Ref.of[IO, List[(AutocompleteRequest, List[Choice])]](Nil)
      edits <- Ref.of[IO, List[(String, List[String])]](Nil)
      users <- Ref.of[IO, List[String]](Nil)
    yield new FakeDiscordGateway(
      input,
      requests,
      threads,
      reactions,
      tags,
      failTagEdits,
      regs,
      reps,
      eds,
      posts,
      sugg,
      edits,
      users
    )
