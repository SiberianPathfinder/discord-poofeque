package poofeque.bot

import munit.FunSuite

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
    "MOVIE_EVENT_ID"           -> "505"
  )

  test("reads all variables") {
    assertEquals(
      BotConfig.fromEnv(full),
      Right(BotConfig("tok", "42", "123", MovieConfigFixture.config))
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
