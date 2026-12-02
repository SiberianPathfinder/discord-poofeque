package poofeque.discord.rest

import cats.MonadThrow
import cats.syntax.applicativeError.*
import cats.syntax.either.*
import cats.syntax.functor.*
import io.circe.parser.decode
import io.circe.Decoder
import sttp.client4.Backend
import sttp.model.StatusCode
import sttp.model.Uri
import sttp.tapir.client.sttp4.SttpClientInterpreter

/**
 * REST-клиент Discord API поверх tapir-эндпоинтов.
 *
 * Ответ Discord с ошибкой становится [[DiscordApiError.Rejected]]. Сетевые сбои и ошибки
 * декодирования становятся [[DiscordApiError.Transport]].
 *
 * @param backend
 *   HTTP-бэкенд, например `Http4sBackend` или `BackendStub` в тестах
 * @param botToken
 *   токен бота; добавляется в заголовок `Authorization: Bot <token>`
 */
final class DiscordRestClient[F[_]: MonadThrow](
    backend: Backend[F],
    botToken: String,
    baseUri: Uri
):

  private val interpreter = SttpClientInterpreter()

  private val auth = s"Bot $botToken"

  def registerCommands(
      applicationId: String,
      guildId: String,
      commands: List[CommandDefinition]
  ): F[Either[DiscordApiError, List[RegisteredCommand]]] =
    val call = interpreter.toClientThrowDecodeFailures(
      DiscordEndpoints.registerCommands,
      Some(baseUri),
      backend
    )
    run(call((applicationId, guildId, auth, commands)))

  def createInteractionResponse(
      interactionId: String,
      interactionToken: String,
      response: InteractionResponse
  ): F[Either[DiscordApiError, Unit]] =
    val call = interpreter.toClientThrowDecodeFailures(
      DiscordEndpoints.createInteractionResponse,
      Some(baseUri),
      backend
    )
    run(call((interactionId, interactionToken, response)))

  def editOriginalResponse(
      applicationId: String,
      interactionToken: String,
      content: String
  ): F[Either[DiscordApiError, Unit]] =
    val call = interpreter.toClientThrowDecodeFailures(
      DiscordEndpoints.editOriginalResponse,
      Some(baseUri),
      backend
    )
    run(call((applicationId, interactionToken, MessageContent(content)))).map(_.void)

  def createAutocompleteResponse(
      interactionId: String,
      interactionToken: String,
      choices: List[AutocompleteChoice]
  ): F[Either[DiscordApiError, Unit]] =
    val call = interpreter.toClientThrowDecodeFailures(
      DiscordEndpoints.createAutocompleteResponse,
      Some(baseUri),
      backend
    )
    run(call((interactionId, interactionToken, AutocompleteResponse.of(choices)))).map(_.void)

  def channel(channelId: String): F[Either[DiscordApiError, ChannelInfo]] =
    val call = interpreter.toClientThrowDecodeFailures(
      DiscordEndpoints.channel,
      Some(baseUri),
      backend
    )
    decoded[ChannelInfo](call((channelId, auth)))

  def activeThreads(guildId: String): F[Either[DiscordApiError, ThreadListing]] =
    val call = interpreter.toClientThrowDecodeFailures(
      DiscordEndpoints.activeThreads,
      Some(baseUri),
      backend
    )
    decoded[ThreadListing](call((guildId, auth)))

  /** Одна страница публичных архивных тредов. `before` — время архивации последнего треда. */
  def archivedThreads(
      forumId: String,
      before: Option[String],
      limit: Int
  ): F[Either[DiscordApiError, ThreadListing]] =
    val call = interpreter.toClientThrowDecodeFailures(
      DiscordEndpoints.archivedThreads,
      Some(baseUri),
      backend
    )
    decoded[ThreadListing](call((forumId, before, limit, auth)))

  def user(userId: String): F[Either[DiscordApiError, DiscordUser]] =
    val call = interpreter.toClientThrowDecodeFailures(
      DiscordEndpoints.user,
      Some(baseUri),
      backend
    )
    decoded[DiscordUser](call((userId, auth)))

  def getMessage(channelId: String, messageId: String): F[Either[DiscordApiError, DiscordMessage]] =
    val call = interpreter.toClientThrowDecodeFailures(
      DiscordEndpoints.getMessage,
      Some(baseUri),
      backend
    )
    decoded[DiscordMessage](call((channelId, messageId, auth)))

  def editThread(
      threadId: String,
      update: ThreadTagsUpdate
  ): F[Either[DiscordApiError, Unit]] =
    val call = interpreter.toClientThrowDecodeFailures(
      DiscordEndpoints.editThread,
      Some(baseUri),
      backend
    )
    run(call((threadId, auth, update))).map(_.void)

  def createMessage(channelId: String, content: String): F[Either[DiscordApiError, Unit]] =
    val call = interpreter.toClientThrowDecodeFailures(
      DiscordEndpoints.createMessage,
      Some(baseUri),
      backend
    )
    run(call((channelId, auth, MessageContent(content)))).map(_.void)

  private def run[O](
      result: F[Either[(StatusCode, String), O]]
  ): F[Either[DiscordApiError, O]] =
    result.attempt.map {
      case Right(Right(output))        => Right(output)
      case Right(Left((status, body))) => Left(DiscordApiError.Rejected(status.code, body))
      case Left(error)                 => Left(DiscordApiError.Transport(error))
    }

  /** Тело ответа читается как JSON; ошибка разбора считается сбоем декодирования. */
  private def decoded[A: Decoder](
      result: F[Either[(StatusCode, String), String]]
  ): F[Either[DiscordApiError, A]] =
    run(result).map(_.flatMap(body => decode[A](body).leftMap(DiscordApiError.Transport(_))))
