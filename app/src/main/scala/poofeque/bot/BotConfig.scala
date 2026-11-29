package poofeque.bot

/** Ошибки чтения конфига из окружения. */
enum BotConfigError:
  case MissingVariable(name: String)

/**
 * Настройки бота из переменных окружения.
 *
 * @param token
 *   токен бота (`DISCORD_TOKEN`), в логи не выводится
 * @param applicationId
 *   id приложения (`DISCORD_APPLICATION_ID`), нужен для регистрации команд
 * @param guildId
 *   id сервера (`DISCORD_GUILD_ID`), команды регистрируются только в нём
 * @param movie
 *   настройки `/movie` (`MOVIE_*`)
 */
final case class BotConfig(
    token: String,
    applicationId: String,
    guildId: String,
    movie: MovieConfig
)

object BotConfig:

  def fromEnv(env: Map[String, String]): Either[BotConfigError, BotConfig] =
    def required(name: String): Either[BotConfigError, String] =
      env.get(name).map(_.trim).filter(_.nonEmpty).toRight(BotConfigError.MissingVariable(name))

    for
      token    <- required("DISCORD_TOKEN")
      appId    <- required("DISCORD_APPLICATION_ID")
      guild    <- required("DISCORD_GUILD_ID")
      forum    <- required("MOVIE_FORUM_ID")
      channel  <- required("MOVIE_CHANNEL_ID")
      replaced <- required("MOVIE_REPLACEMENT_TAG_ID")
      role     <- required("MOVIE_PING_ROLE_ID")
      emoji    <- required("MOVIE_EMOJI")
      event    <- required("MOVIE_EVENT_ID")
    yield BotConfig(token, appId, guild, MovieConfig(forum, channel, replaced, role, emoji, event))
