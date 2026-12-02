package poofeque.bot

import poofeque.db.DatabaseConfig

/** Ошибки чтения конфига из окружения. */
enum BotConfigError:
  case MissingVariable(name: String)
  case InvalidPort(name: String, value: String)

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
 * @param database
 *   подключение к Postgres (`POSTGRES_*`)
 */
final case class BotConfig(
    token: String,
    applicationId: String,
    guildId: String,
    movie: MovieConfig,
    database: DatabaseConfig
)

object BotConfig:

  def fromEnv(env: Map[String, String]): Either[BotConfigError, BotConfig] =
    def required(name: String): Either[BotConfigError, String] =
      env.get(name).map(_.trim).filter(_.nonEmpty).toRight(BotConfigError.MissingVariable(name))

    def port(name: String): Either[BotConfigError, Int] =
      env.get(name).map(_.trim).filter(_.nonEmpty) match
        case None        => Right(DefaultPostgresPort)
        case Some(value) =>
          value.toIntOption
            .filter(p => p > 0 && p <= MaxPort)
            .toRight(BotConfigError.InvalidPort(name, value))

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
      dbHost   <- required("POSTGRES_HOST")
      dbPort   <- port("POSTGRES_PORT")
      database <- required("POSTGRES_DB")
      dbUser   <- required("POSTGRES_USER")
      password <- required("POSTGRES_PASSWORD")
    yield BotConfig(
      token,
      appId,
      guild,
      MovieConfig(forum, channel, replaced, role, emoji, event),
      DatabaseConfig(dbHost, dbPort, database, dbUser, password)
    )

  private val DefaultPostgresPort = 5432
  private val MaxPort             = 65535
