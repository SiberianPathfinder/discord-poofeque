package poofeque.bot

/** Ошибки разбора входа `/movie`. */
enum MovieInputError:

  /** Тег фильма не задан: это единственная обязательная опция. */
  case MissingTag

/**
 * Вход `/movie`: тег фильма, форум, канал анонса и тег замены. Значения приходят из опций команды
 * или из запроса `MovieService.Draw`, сервер задаёт команда или конфиг. Незаданные необязательные
 * опции берутся из [[MovieConfig]].
 */
final case class MovieInput(
    guildId: String,
    forumId: String,
    tagId: String,
    channelId: String,
    replacementTagId: String
)

object MovieInput:

  /** Имена опций. Их использует команда при регистрации, `MovieService` строит из полей запроса. */
  val Tag: String            = "tag"
  val Forum: String          = "forum"
  val Channel: String        = "channel"
  val ReplacementTag: String = "replacement_tag"

  /** Пустая строка считается незаданной опцией. */
  def fromOptions(
      guildId: String,
      defaults: MovieConfig,
      options: Map[String, String]
  ): Either[MovieInputError, MovieInput] =
    def option(name: String, default: String): String =
      options.get(name).map(_.trim).filter(_.nonEmpty).getOrElse(default)

    options
      .get(Tag)
      .map(_.trim)
      .filter(_.nonEmpty)
      .toRight(MovieInputError.MissingTag)
      .map { tag =>
        MovieInput(
          guildId,
          option(Forum, defaults.forumId),
          tag,
          option(Channel, defaults.channelId),
          option(ReplacementTag, defaults.replacementTagId)
        )
      }
