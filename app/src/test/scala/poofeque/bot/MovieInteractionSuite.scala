package poofeque.bot

import cats.effect.IO
import munit.CatsEffectSuite
import org.typelevel.log4cats.LoggerFactory
import org.typelevel.log4cats.slf4j.Slf4jFactory
import poofeque.bot.discord.FakeDiscordGateway
import poofeque.discord.{AutocompleteRequest, Choice, CommandOption, ForumTag, Interaction}

class MovieInteractionSuite extends CatsEffectSuite:

  private val config = MovieConfigFixture.config

  private given LoggerFactory[IO] = Slf4jFactory.create[IO]

  private val tag = MovieFixture.tag

  private def call(options: Map[String, String] = Map.empty) = Interaction(
    "79",
    "tok",
    Some("123"),
    "movie",
    Map(MovieInput.Tag -> tag) ++ options
  )

  private def movie(
      gw: FakeDiscordGateway,
      posts: List[MoviePost] = MovieFixture.posts
  ): IO[MovieInteraction[IO]] =
    for
      store     <- InMemoryMovieStore.create(posts)
      publisher <- MovieFixture.publisher(gw, store)
      logger    <- LoggerFactory[IO].create
    yield new MovieInteraction[IO](gw, publisher, logger, config)

  private val announcement = MoviePublisher.announcement(config, "123", "1")

  test("only the tag is required, the other options are optional") {
    for
      gw <- FakeDiscordGateway.create(Nil)
      m  <- movie(gw)
    yield
      assertEquals(
        m.command.options.map(_.name),
        List("tag", "channel", "replacement_tag")
      )
      assertEquals(
        m.command.options.collect {
          case CommandOption.Text(name, _, _, false)    => name
          case CommandOption.Channel(name, _, _, false) => name
        },
        List("channel", "replacement_tag")
      )
  }

  test("without options it uses the default channel and replacement tag") {
    val c = call()
    for
      gw    <- FakeDiscordGateway.create(List(c))
      m     <- movie(gw)
      _     <- m.handle(c)
      edits <- gw.edits.get
      posts <- gw.posts.get
      tags  <- gw.tagEdits.get
    yield
      assertEquals(tags, List("1" -> List(config.replacementTagId)))
      assertEquals(posts, List(config.channelId -> announcement))
      assertEquals(edits.map(_._2), List("🎬 **Alien**, шанс 100.0%"))
  }

  test("given channel and replacement tag override the defaults") {
    val c = call(
      Map(
        MovieInput.Channel        -> "300",
        MovieInput.ReplacementTag -> "400"
      )
    )
    for
      gw    <- FakeDiscordGateway.create(List(c))
      m     <- movie(gw)
      _     <- m.handle(c)
      posts <- gw.posts.get
      tags  <- gw.tagEdits.get
    yield
      assertEquals(tags, List("1" -> List("400")))
      assertEquals(posts, List("300" -> announcement))
  }

  test("a failed retag reports the film and does not announce") {
    val c = call()
    for
      gw    <- FakeDiscordGateway.create(List(c), failTagEdits = true)
      m     <- movie(gw)
      _     <- m.handle(c)
      edits <- gw.edits.get
      posts <- gw.posts.get
    yield
      assertEquals(posts, Nil)
      assertEquals(
        edits.map(_._2),
        List("🎬 **Alien**, шанс 100.0%\n❌ Не удалось поменять теги поста, анонс не опубликован")
      )
  }

  test("no films with reactions means no retag and no announcement") {
    val c = call()
    for
      gw    <- FakeDiscordGateway.create(List(c))
      m     <- movie(gw, MovieFixture.posts.map(_.copy(reactions = 0)))
      _     <- m.handle(c)
      tags  <- gw.tagEdits.get
      posts <- gw.posts.get
    yield
      assertEquals(tags, Nil)
      assertEquals(posts, Nil)
  }

  test("suggests tags of the movie forum") {
    val request = AutocompleteRequest(
      "80",
      "tok",
      Some("123"),
      "movie",
      MovieInput.Tag,
      "дра",
      Map.empty
    )
    val tags = List(ForumTag("200", "Драма"), ForumTag("201", "Комедия"))
    for
      gw   <- FakeDiscordGateway.create(Nil, tags = tags)
      m    <- movie(gw)
      sugg <- m.suggest(request)
    yield assertEquals(sugg, List(Choice("Драма", "200")))
  }

  test("announcement links the thread and the event and pings the role") {
    val text = MoviePublisher.announcement(config, "123", "77")
    assert(text.contains("<#77>"), text)
    assert(text.contains("<@&503>"), text)
    assert(text.contains("<:cat:504>"), text)
    assert(text.contains("(https://discord.com/events/123/505)"), text)
  }
