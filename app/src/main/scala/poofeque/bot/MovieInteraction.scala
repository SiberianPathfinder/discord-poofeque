package poofeque.bot

import cats.MonadThrow
import cats.syntax.applicative.*
import cats.syntax.applicativeError.*
import cats.syntax.flatMap.*
import cats.syntax.functor.*
import java.util.Locale
import org.typelevel.log4cats.Logger
import poofeque.bot.discord.DiscordGateway
import poofeque.discord.{
  AutocompleteRequest,
  ChannelKind,
  Choice,
  CommandOption,
  Interaction,
  SlashCommand
}

/**
 * `/movie`: запускает [[MoviePublisher]] и пишет итог в ответ на вызов. Тег, форум и канал
 * подсказываются по тегам форума. Ответ содержит фильм и шанс.
 */
final class MovieInteraction[F[_]: MonadThrow](
    gateway: DiscordGateway[F],
    publisher: MoviePublisher[F],
    logger: Logger[F],
    config: MovieConfig
) extends SlashInteraction[F]:

  val command: SlashCommand = SlashCommand(
    "movie",
    "Анонс киновочинга по фильму из форума",
    List(
      CommandOption.Text(MovieInput.Tag, "Тег фильма на форуме", suggestions = true),
      CommandOption.Channel(
        MovieInput.Forum,
        "Форум с фильмами",
        List(ChannelKind.Forum),
        required = false
      ),
      CommandOption.Channel(
        MovieInput.Channel,
        "Канал для анонса",
        List(ChannelKind.Text, ChannelKind.Announcement),
        required = false
      ),
      CommandOption.Text(
        MovieInput.ReplacementTag,
        "Тег, который заменит теги выбранного фильма",
        suggestions = true,
        required = false
      )
    )
  )

  /** Подсказки тегов выбранного форума, без форума по умолчанию. */
  override def suggest(request: AutocompleteRequest): F[List[Choice]] =
    if Set(MovieInput.Tag, MovieInput.ReplacementTag).contains(request.focusedOption) then
      gateway
        .forumTags(request.options.getOrElse(MovieInput.Forum, config.forumId))
        .map { tags =>
          val typed = request.typed.trim.toLowerCase(Locale.ROOT)
          tags
            .filter(_.name.toLowerCase(Locale.ROOT).contains(typed))
            .take(MaxChoices)
            .map(t => Choice(t.name, t.id))
        }
    else Nil.pure[F]

  def handle(interaction: Interaction): F[Unit] =
    gateway.reply(interaction, FilteringText) >>
      (interaction.guildId match
        case None          => gateway.editReply(interaction, NotInGuild)
        case Some(guildId) =>
          MovieInput.fromOptions(guildId, config, interaction.options) match
            case Left(MovieInputError.MissingTag) =>
              gateway.editReply(interaction, "❌ Не задана опция `tag`")
            case Right(input) =>
              publisher
                .publish(input)
                .flatMap(outcome => gateway.editReply(interaction, describe(outcome)))
                .handleErrorWith { e =>
                  logger.error(e)(s"movie failed for interaction ${interaction.id}") >>
                    gateway.editReply(interaction, "❌ Не удалось выбрать фильм, подробности в логе")
                })

  private def describe(outcome: MovieOutcome): String = outcome match
    case MovieOutcome.NoFilms            => NoFilms
    case MovieOutcome.Published(movie)   => pickedText(movie)
    case MovieOutcome.RetagFailed(movie) =>
      pickedText(movie) + "\n❌ Не удалось поменять теги поста, анонс не опубликован"

  private def pickedText(movie: MovieChance): String =
    s"🎬 **${movie.title}**, шанс ${movie.percent}"

  private val FilteringText = "🔍 filtering..."
  private val NotInGuild    = "❌ Команда работает только на сервере"
  private val NoFilms       = "🤷 Нет фильмов с реакциями под этим тегом"

  /** Больше вариантов Discord не примет. */
  private val MaxChoices = 25
