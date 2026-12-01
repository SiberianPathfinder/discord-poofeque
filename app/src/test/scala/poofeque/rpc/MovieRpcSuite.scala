package poofeque.rpc

import cats.effect.IO
import cats.effect.std.Random
import connectrpc.Code
import me.ivovk.connect_rpc_scala.ConnectException
import munit.CatsEffectSuite
import org.typelevel.log4cats.LoggerFactory
import org.typelevel.otel4s.metrics.Histogram
import org.typelevel.log4cats.slf4j.Slf4jFactory
import poofeque.bot.{MovieCandidates, MovieConfigFixture, MoviePublisher}
import poofeque.bot.discord.FakeDiscordGateway
import poofeque.discord.ForumThread
import poofeque.v1.movie.{DrawRequest, DrawResponse, Movie, PreviewRequest}

class MovieRpcSuite extends CatsEffectSuite:

  private given LoggerFactory[IO] = Slf4jFactory.create[IO]

  private val config = MovieConfigFixture.config
  private val tag    = "200"

  // Единственный пост с тегом и реакциями: выбор детерминирован.
  private val threads   = List(ForumThread("1", "Alien", List(tag)), ForumThread("2", "Other", Nil))
  private val reactions = Map("1" -> 3)
  private val alien     = Movie("1", "Alien", 3, 1.0)

  private def rpc(gw: FakeDiscordGateway): IO[MovieRpc[IO]] =
    for
      random <- Random.scalaUtilRandom[IO]
      logger <- LoggerFactory[IO].create
    yield MovieRpc[IO](
      MoviePublisher[IO](gw, random, logger, config, Histogram.noop),
      MovieCandidates[IO](gw, logger),
      "123",
      config
    )

  test("draw publishes the chosen film with defaults from the config") {
    for
      gw    <- FakeDiscordGateway.create(Nil, threads, reactions)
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
      gw    <- FakeDiscordGateway.create(Nil, threads, reactions)
      _     <- rpc(gw).flatMap(_.draw(DrawRequest(tag, Some("900"), Some("901"))))
      posts <- gw.posts.get
      tags  <- gw.tagEdits.get
    yield
      assertEquals(tags, List("1" -> List("901")))
      assertEquals(posts.map(_._1), List("900"))
  }

  test("draw reports no films without retagging or announcing") {
    for
      gw    <- FakeDiscordGateway.create(Nil, threads, Map.empty)
      resp  <- rpc(gw).flatMap(_.draw(DrawRequest(tag)))
      posts <- gw.posts.get
      tags  <- gw.tagEdits.get
    yield
      assertEquals(resp.outcome.noFilms, Some(DrawResponse.NoFilms()))
      assertEquals(tags, Nil)
      assertEquals(posts, Nil)
  }

  test("draw reports a failed retag as an outcome, not an error") {
    for
      gw    <- FakeDiscordGateway.create(Nil, threads, reactions, failTagEdits = true)
      resp  <- rpc(gw).flatMap(_.draw(DrawRequest(tag)))
      posts <- gw.posts.get
    yield
      assertEquals(resp.outcome.retagFailed.flatMap(_.movie), Some(alien))
      assertEquals(posts, Nil)
  }

  test("draw without a tag is invalid_argument") {
    for
      gw     <- FakeDiscordGateway.create(Nil, threads, reactions)
      result <- rpc(gw).flatMap(_.draw(DrawRequest(" "))).attempt
    yield assertEquals(result, Left(ConnectException(Code.InvalidArgument, "tag_id is required")))
  }

  test("preview lists candidates by chance and changes nothing in Discord") {
    val two = List(ForumThread("1", "Alien", List(tag)), ForumThread("3", "Brazil", List(tag)))
    for
      gw    <- FakeDiscordGateway.create(Nil, two, Map("1" -> 1, "3" -> 3))
      resp  <- rpc(gw).flatMap(_.preview(PreviewRequest(tag)))
      posts <- gw.posts.get
      tags  <- gw.tagEdits.get
    yield
      assertEquals(resp.movies, List(Movie("3", "Brazil", 3, 0.75), Movie("1", "Alien", 1, 0.25)))
      assertEquals(tags, Nil)
      assertEquals(posts, Nil)
  }

  test("preview without a tag is invalid_argument") {
    for
      gw     <- FakeDiscordGateway.create(Nil)
      result <- rpc(gw).flatMap(_.preview(PreviewRequest())).attempt
    yield assertEquals(result, Left(ConnectException(Code.InvalidArgument, "tag_id is required")))
  }
