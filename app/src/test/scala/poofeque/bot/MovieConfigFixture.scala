package poofeque.bot

/** Фейковые настройки `/movie` для тестов. */
object MovieConfigFixture:

  val config: MovieConfig = MovieConfig(
    forumId = "500",
    channelId = "501",
    replacementTagId = "502",
    pingRoleId = "503",
    emoji = "<:cat:504>",
    eventId = "505"
  )
