package poofeque.bot

import cats.Applicative
import poofeque.bot.discord.DiscordGateway
import poofeque.discord.{Interaction, SlashCommand}

/** `/ping` отвечает `pong 🚀`. */
final class PingInteraction[F[_]: Applicative](gateway: DiscordGateway[F])
    extends SlashInteraction[F]:

  val command: SlashCommand = SlashCommand("ping", "Ответить pong")

  def handle(interaction: Interaction): F[Unit] =
    gateway.reply(interaction, "pong 🚀")
