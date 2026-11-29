package poofeque

import cats.effect.IO
import cats.effect.std.Random
import io.circe.Json
import munit.CatsEffectSuite
import org.http4s.circe.CirceEntityCodec.*
import org.http4s.implicits.*
import org.http4s.{HttpApp, Method, Request, Status}
import org.typelevel.log4cats.LoggerFactory
import org.typelevel.log4cats.slf4j.Slf4jFactory
import poofeque.bot.{MovieConfigFixture, MoviePublisher}
import poofeque.bot.discord.FakeDiscordGateway
import poofeque.discord.ForumThread
import poofeque.http.Routes

class RoutesSuite extends CatsEffectSuite:

  private given LoggerFactory[IO] = Slf4jFactory.create[IO]

  private val guild = "123"
  private val tag   = "200"

  // Единственный пост с тегом и реакциями: выбор детерминирован.
  private val threads   = List(ForumThread("1", "Alien", List(tag)))
  private val reactions = Map("1" -> 3)

  private def app(gw: FakeDiscordGateway): IO[HttpApp[IO]] =
    for
      random <- Random.scalaUtilRandom[IO]
      logger <- LoggerFactory[IO].create
      config = MovieConfigFixture.config
    yield Routes.httpApp(new MoviePublisher[IO](gw, random, logger, config), guild, config, logger)

  private def cinemawatching(body: Json) =
    Request[IO](Method.POST, uri"/cinemawatching").withEntity(body)

  test("health returns 200 with body ok") {
    for
      gw   <- FakeDiscordGateway.create(Nil)
      http <- app(gw)
      resp <- http.run(Request[IO](Method.GET, uri"/health"))
      body <- resp.as[String]
    yield
      assertEquals(resp.status, Status.Ok)
      assertEquals(body, "ok")
  }

  test("unknown path returns 404") {
    for
      gw   <- FakeDiscordGateway.create(Nil)
      http <- app(gw)
      resp <- http.run(Request[IO](Method.GET, uri"/nope"))
    yield assertEquals(resp.status, Status.NotFound)
  }

  test("cinemawatching publishes the chosen film and returns it") {
    val body = Json.obj("tag" -> Json.fromString(tag))
    for
      gw    <- FakeDiscordGateway.create(Nil, threads, reactions)
      http  <- app(gw)
      resp  <- http.run(cinemawatching(body))
      json  <- resp.as[Json]
      posts <- gw.posts.get
      tags  <- gw.tagEdits.get
    yield
      assertEquals(resp.status, Status.Ok)
      assertEquals(json.hcursor.get[String]("result"), Right("published"))
      assertEquals(json.hcursor.get[String]("title"), Right("Alien"))
      assertEquals(tags.map(_._1), List("1"))
      assertEquals(posts.size, 1)
  }

  test("cinemawatching without a tag is a bad request") {
    for
      gw   <- FakeDiscordGateway.create(Nil, threads, reactions)
      http <- app(gw)
      resp <- http.run(cinemawatching(Json.obj()))
    yield assertEquals(resp.status, Status.BadRequest)
  }

  test("cinemawatching with a body that is not an object of strings is a bad request") {
    for
      gw   <- FakeDiscordGateway.create(Nil, threads, reactions)
      http <- app(gw)
      resp <- http.run(cinemawatching(Json.obj("tag" -> Json.fromInt(1))))
    yield assertEquals(resp.status, Status.BadRequest)
  }

  test("cinemawatching reports no films without publishing") {
    val body = Json.obj("tag" -> Json.fromString(tag))
    for
      gw    <- FakeDiscordGateway.create(Nil, threads, Map.empty)
      http  <- app(gw)
      resp  <- http.run(cinemawatching(body))
      json  <- resp.as[Json]
      posts <- gw.posts.get
    yield
      assertEquals(resp.status, Status.Ok)
      assertEquals(json.hcursor.get[String]("result"), Right("no_films"))
      assertEquals(posts, Nil)
  }

  test("cinemawatching answers 502 when the retag fails and does not announce") {
    val body = Json.obj("tag" -> Json.fromString(tag))
    for
      gw    <- FakeDiscordGateway.create(Nil, threads, reactions, failTagEdits = true)
      http  <- app(gw)
      resp  <- http.run(cinemawatching(body))
      json  <- resp.as[Json]
      posts <- gw.posts.get
    yield
      assertEquals(resp.status, Status.BadGateway)
      assertEquals(json.hcursor.get[String]("result"), Right("retag_failed"))
      assertEquals(posts, Nil)
  }
