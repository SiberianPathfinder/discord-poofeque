package poofeque.bot

import munit.FunSuite

class MovieInputSuite extends FunSuite:

  private val defaults = MovieConfigFixture.config

  test("tag is required") {
    assertEquals(
      MovieInput.fromOptions("123", defaults, Map.empty),
      Left(MovieInputError.MissingTag)
    )
  }

  test("a blank tag counts as missing") {
    assertEquals(
      MovieInput.fromOptions("123", defaults, Map(MovieInput.Tag -> "   ")),
      Left(MovieInputError.MissingTag)
    )
  }

  test("missing options take the defaults") {
    assertEquals(
      MovieInput.fromOptions("123", defaults, Map(MovieInput.Tag -> "200")),
      Right(
        MovieInput(
          "123",
          defaults.forumId,
          "200",
          defaults.channelId,
          defaults.replacementTagId
        )
      )
    )
  }

  test("given options override the defaults") {
    val options = Map(
      MovieInput.Tag            -> "200",
      MovieInput.Forum          -> "301",
      MovieInput.Channel        -> "302",
      MovieInput.ReplacementTag -> "303"
    )
    assertEquals(
      MovieInput.fromOptions("123", defaults, options),
      Right(MovieInput("123", "301", "200", "302", "303"))
    )
  }
