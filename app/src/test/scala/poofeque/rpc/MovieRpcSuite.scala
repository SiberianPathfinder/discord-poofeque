package poofeque.rpc

import cats.effect.IO
import connectrpc.Code
import me.ivovk.connect_rpc_scala.ConnectException
import munit.CatsEffectSuite
import org.typelevel.log4cats.LoggerFactory
import org.typelevel.log4cats.slf4j.Slf4jFactory
import poofeque.bot.{
  InMemoryMovieStore,
  MovieCandidates,
  MovieConfigFixture,
  MovieFixture,
  MoviePost
}
import poofeque.bot.discord.FakeDiscordGateway
import poofeque.v1.movie.{DrawRequest, DrawResponse, Movie, PreviewRequest}

class MovieRpcSuite extends CatsEffectSuite:

  private given LoggerFactory[IO] = Slf4jFactory.create[IO]

  private val config = MovieConfigFixture.config
  private val tag    = MovieFixture.tag
  private val alien  = Movie("1", "Alien", 3, 1.0, "701", "user701")

  private def rpc(
      gw: FakeDiscordGateway,
      posts: List[MoviePost] = MovieFixture.posts
  ): IO[MovieRpc[IO]] =
    for
      store     <- InMemoryMovieStore.create(posts)
      publisher <- MovieFixture.publisher(gw, store)
      logger    <- LoggerFactory[IO].create
    yield MovieRpc[IO](publisher, MovieCandidates[IO](store, logger), "123", config)

  test("draw publishes the chosen film with defaults from the config") {
    for
      gw    <- FakeDiscordGateway.create(Nil)
      resp  <- rpc(gw).flatMap(_.draw(DrawRequest(tag)))
      posts <- gw.posts.get
      tags  <- gw.tagEdits.get
    yield
      assertEquals(resp.outcome.published.flatMap(_.movie), Some(alien))
      assertEquals(tags, List("1" -> List(config.replacementTagId)))
      assertEquals(posts.map(_._1), List(config.channelId))
  }

  test("draw uses the channel and the replacement tag from the request") {
    for
      gw    <- FakeDiscordGateway.create(Nil)
      _     <- rpc(gw).flatMap(_.draw(DrawRequest(tag, Some("900"), Some("901"))))
      posts <- gw.posts.get
      tags  <- gw.tagEdits.get
    yield
      assertEquals(tags, List("1" -> List("901")))
      assertEquals(posts.map(_._1), List("900"))
  }

  test("draw reports no films without retagging or announcing") {
    for
      gw   <- FakeDiscordGateway.create(Nil)
      resp <- rpc(gw, MovieFixture.posts.map(_.copy(tagIds = Nil)))
        .flatMap(_.draw(DrawRequest(tag)))
      posts <- gw.posts.get
      tags  <- gw.tagEdits.get
    yield
      assertEquals(resp.outcome.noFilms, Some(DrawResponse.NoFilms()))
      assertEquals(tags, Nil)
      assertEquals(posts, Nil)
  }

  test("draw reports a failed retag as an outcome, not an error") {
    for
      gw    <- FakeDiscordGateway.create(Nil, failTagEdits = true)
      resp  <- rpc(gw).flatMap(_.draw(DrawRequest(tag)))
      posts <- gw.posts.get
    yield
      assertEquals(resp.outcome.retagFailed.flatMap(_.movie), Some(alien))
      assertEquals(posts, Nil)
  }

  test("draw without a tag is invalid_argument") {
    for
      gw     <- FakeDiscordGateway.create(Nil)
      result <- rpc(gw).flatMap(_.draw(DrawRequest(" "))).attempt
    yield assertEquals(result, Left(ConnectException(Code.InvalidArgument, "tag_id is required")))
  }

  test("preview lists candidates by the authors chance and changes nothing in Discord") {
    // Авторы поровну, внутри 703 фильмы с весами 3 + 1 и 0 + 1
    val three = List(
      MoviePost("1", "Alien", "701", "user701", List(tag), 1),
      MoviePost("3", "Brazil", "703", "user703", List(tag), 3),
      MoviePost("5", "Casino", "703", "user703", List(tag), 0)
    )
    for
      gw    <- FakeDiscordGateway.create(Nil)
      resp  <- rpc(gw, three).flatMap(_.preview(PreviewRequest(tag)))
      posts <- gw.posts.get
      tags  <- gw.tagEdits.get
    yield
      assertEquals(
        resp.movies,
        List(
          Movie("1", "Alien", 1, 0.5, "701", "user701"),
          Movie("3", "Brazil", 3, 0.4, "703", "user703"),
          Movie("5", "Casino", 0, 0.1, "703", "user703")
        )
      )
      assertEquals(tags, Nil)
      assertEquals(posts, Nil)
  }

  test("preview without a tag is invalid_argument") {
    for
      gw     <- FakeDiscordGateway.create(Nil)
      result <- rpc(gw).flatMap(_.preview(PreviewRequest())).attempt
    yield assertEquals(result, Left(ConnectException(Code.InvalidArgument, "tag_id is required")))
  }
