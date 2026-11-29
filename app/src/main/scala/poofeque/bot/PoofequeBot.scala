package poofeque.bot

import cats.syntax.eq.*
import cats.effect.Concurrent
import cats.syntax.flatMap.*
import cats.syntax.applicativeError.*
import cats.syntax.apply.*
import cats.syntax.functor.*
import org.typelevel.log4cats.{Logger, LoggerFactory}
import poofeque.bot.discord.DiscordGateway
import poofeque.discord.{AutocompleteRequest, Inbound, Interaction}

/**
 * Бот: регистрирует команды в гильдии и передаёт каждый вызов нужному обработчику.
 *
 * Команды и запросы подсказок обрабатываются параллельно (до восьми сразу), поэтому долгая команда
 * не задерживает остальные. Ошибка одного обработчика логируется и не останавливает поток вызовов.
 * Создаётся через [[PoofequeBot.create]], который проверяет имена команд.
 */
final class PoofequeBot[F[_]: Concurrent] private (
    gateway: DiscordGateway[F],
    guildId: String,
    handlers: List[SlashInteraction[F]]
)(using logger: Logger[F]):

  private val MaxConcurrentInteractions = 8

  private val byName: Map[String, SlashInteraction[F]] =
    handlers.map(h => h.command.name -> h).toMap

  def run: F[Unit] =
    gateway.registerCommands(guildId, handlers.map(_.command)) *>
      gateway.interactions.parEvalMap(MaxConcurrentInteractions)(dispatch).compile.drain

  private def dispatch(inbound: Inbound): F[Unit] = inbound match
    case Inbound.Command(interaction) => command(interaction)
    case Inbound.Suggest(request)     => suggest(request)

  private def command(interaction: Interaction): F[Unit] =
    byName.get(interaction.commandName) match
      case Some(handler) =>
        handler
          .handle(interaction)
          .handleErrorWith(e => logger.error(e)(s"Failed to handle interaction ${interaction.id}"))
      case None =>
        logger.warn(s"No handler for command '${interaction.commandName}'")

  private def suggest(request: AutocompleteRequest): F[Unit] =
    byName.get(request.commandName) match
      case Some(handler) =>
        handler
          .suggest(request)
          .flatMap(choices => gateway.suggest(request, choices))
          .handleErrorWith(e => logger.error(e)(s"Failed to suggest for interaction ${request.id}"))
      case None =>
        logger.warn(s"No handler for command '${request.commandName}'")

object PoofequeBot:

  def create[F[_]: Concurrent](
      gateway: DiscordGateway[F],
      guildId: String,
      handlers: List[SlashInteraction[F]]
  )(using loggers: LoggerFactory[F]): F[Either[BotError, PoofequeBot[F]]] =
    val names = handlers.map(_.command.name)
    if names.distinct.size === names.size then
      loggers.create.map(logger =>
        Right(new PoofequeBot(gateway, guildId, handlers)(using Concurrent[F], logger))
      )
    else
      Concurrent[F].pure(
        Left(BotError.DuplicateCommand(names.diff(names.distinct).distinct))
      )
