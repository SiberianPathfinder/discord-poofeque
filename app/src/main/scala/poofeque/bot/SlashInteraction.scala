package poofeque.bot

import cats.Applicative
import cats.syntax.applicative.*
import scala.annotation.unused
import poofeque.discord.{AutocompleteRequest, Choice, Interaction, SlashCommand}

/** Обработчик одной slash-команды. Новая команда — новый класс, реализующий этот трейт. */
trait SlashInteraction[F[_]: Applicative]:

  /** Описание команды, которое регистрируется в Discord. */
  def command: SlashCommand

  /** Обрабатывает вызов. Бот вызывает этот метод только для своей команды. */
  def handle(interaction: Interaction): F[Unit]

  /** Подсказки для опции с `suggestions`. По умолчанию подсказок нет. */
  def suggest(@unused request: AutocompleteRequest): F[List[Choice]] = Nil.pure[F]
