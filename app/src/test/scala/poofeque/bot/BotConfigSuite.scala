package poofeque.bot

import munit.FunSuite
import poofeque.db.DatabaseConfig

class BotConfigSuite extends FunSuite:

  private val full = Map(
    "DISCORD_TOKEN"            -> "tok",
    "DISCORD_APPLICATION_ID"   -> "42",
    "DISCORD_GUILD_ID"         -> "123",
    "MOVIE_FORUM_ID"           -> "500",
    "MOVIE_CHANNEL_ID"         -> "501",
    "MOVIE_REPLACEMENT_TAG_ID" -> "502",
    "MOVIE_PING_ROLE_ID"       -> "503",
    "MOVIE_EMOJI"              -> "<:cat:504>",
    "MOVIE_EVENT_ID"           -> "505",
    "POSTGRES_HOST"            -> "db",
    "POSTGRES_PORT"            -> "5433",
    "POSTGRES_DB"              -> "poofeque",
    "POSTGRES_USER"            -> "bot",
    "POSTGRES_PASSWORD"        -> "secret"
  )

  private val database = DatabaseConfig("db", 5433, "poofeque", "bot", "secret")

  test("reads all variables") {
    assertEquals(
      BotConfig.fromEnv(full),
      Right(BotConfig("tok", "42", "123", MovieConfigFixture.config, database))
    )
  }

  test("postgres port defaults to 5432") {
    assertEquals(
      BotConfig.fromEnv(full - "POSTGRES_PORT").map(_.database.port),
      Right(5432)
    )
  }

  test("a postgres port that is not a port number is an error") {
    assertEquals(
      BotConfig.fromEnv(full.updated("POSTGRES_PORT", "70000")),
      Left(BotConfigError.InvalidPort("POSTGRES_PORT", "70000"))
    )
  }

  test("missing postgres password is an error") {
    assertEquals(
      BotConfig.fromEnv(full - "POSTGRES_PASSWORD"),
      Left(BotConfigError.MissingVariable("POSTGRES_PASSWORD"))
    )
  }

  test("missing guild id is an error") {
    assertEquals(
      BotConfig.fromEnv(full - "DISCORD_GUILD_ID"),
      Left(BotConfigError.MissingVariable("DISCORD_GUILD_ID"))
    )
  }

  test("blank guild id is an error") {
    assertEquals(
      BotConfig.fromEnv(full.updated("DISCORD_GUILD_ID", "  ")),
      Left(BotConfigError.MissingVariable("DISCORD_GUILD_ID"))
    )
  }

  test("missing token is an error") {
    assertEquals(
      BotConfig.fromEnv(full - "DISCORD_TOKEN"),
      Left(BotConfigError.MissingVariable("DISCORD_TOKEN"))
    )
  }

  test("blank application id is an error") {
    assertEquals(
      BotConfig.fromEnv(full.updated("DISCORD_APPLICATION_ID", " ")),
      Left(BotConfigError.MissingVariable("DISCORD_APPLICATION_ID"))
    )
  }

  test("missing movie setting is an error") {
    assertEquals(
      BotConfig.fromEnv(full - "MOVIE_EVENT_ID"),
      Left(BotConfigError.MissingVariable("MOVIE_EVENT_ID"))
    )
  }
