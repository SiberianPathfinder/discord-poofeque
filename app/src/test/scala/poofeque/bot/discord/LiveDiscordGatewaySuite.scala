package poofeque.bot.discord

import cats.effect.IO
import cats.effect.std.Random
import munit.CatsEffectSuite
import org.typelevel.log4cats.LoggerFactory
import org.typelevel.log4cats.slf4j.Slf4jFactory
import org.typelevel.otel4s.metrics.Meter
import poofeque.discord.ForumThread
import poofeque.discord.gateway.{DiscordGatewayClient, GatewaySocket}
import poofeque.discord.rest.{DiscordEndpoints, DiscordRestClient}
import sttp.client4.impl.cats.CatsMonadAsyncError
import sttp.client4.testing.BackendStub
import sttp.model.{StatusCode, Uri}
import cats.effect.Resource

class LiveDiscordGatewaySuite extends CatsEffectSuite:

  private given LoggerFactory[IO] = Slf4jFactory.create[IO]
  private given Meter[IO]         = Meter.noop[IO]

  private val botToken = "tok"
  private val baseUri  = Uri.unsafeParse(DiscordEndpoints.baseUrl)

  /** Шлюз для REST-вызовов: сокет не открывается, interactions здесь не нужны. */
  private def live(backend: BackendStub[IO]): IO[LiveDiscordGateway[IO]] =
    for
      random <- Random.scalaUtilRandom[IO]
      gw     <- DiscordGatewayClient.create[IO](
        _ => Resource.eval(IO.never[GatewaySocket[IO]]),
        botToken,
        IO.unit,
        random
      )
      rest = DiscordRestClient[IO](backend, botToken, baseUri)
    yield LiveDiscordGateway[IO](rest, "42", gw)

  private def stub: BackendStub[IO] = BackendStub(new CatsMonadAsyncError[IO])

  private val activeBody =
    """{"threads":[
      |{"id":"1","parent_id":"100","name":"Alien","owner_id":"701","applied_tags":["200"]},
      |{"id":"9","parent_id":"555","name":"Elsewhere","owner_id":"709","applied_tags":["200"]}
      |],"has_more":false}""".stripMargin

  private val archivedFirst =
    """{"threads":[{"id":"2","parent_id":"100","name":"Brazil","owner_id":"702",
      |"applied_tags":["200"],
      |"thread_metadata":{"archive_timestamp":"2026-01-02T00:00:00Z"}}],"has_more":true}""".stripMargin

  private val archivedSecond =
    """{"threads":[{"id":"3","parent_id":"100","name":"Heat","owner_id":"703",
      |"applied_tags":[],
      |"thread_metadata":{"archive_timestamp":"2026-01-01T00:00:00Z"}}],"has_more":false}""".stripMargin

  test("forumThreads keeps active and archived threads of the forum, following archive pages") {
    val backend = stub
      .whenRequestMatches(_.uri.path.endsWith(List("threads", "active")))
      .thenRespondAdjust(activeBody, StatusCode.Ok)
      .whenRequestMatches(_.uri.toString.contains("before=2026-01-02"))
      .thenRespondAdjust(archivedSecond, StatusCode.Ok)
      .whenRequestMatches(req =>
        req.uri.path.endsWith(List("threads", "archived", "public")) &&
          !req.uri.toString.contains("before=")
      )
      .thenRespondAdjust(archivedFirst, StatusCode.Ok)

    for
      gw      <- live(backend)
      threads <- gw.forumThreads("123", "100")
    yield assertEquals(
      threads,
      List(
        ForumThread("1", "Alien", "701", List("200")),
        ForumThread("2", "Brazil", "702", List("200")),
        ForumThread("3", "Heat", "703", Nil)
      )
    )
  }

  test("username reads the user from Discord") {
    val backend = stub
      .whenRequestMatches(_.uri.path.endsWith(List("users", "701")))
      .thenRespondAdjust("""{"id":"701","username":"ripley"}""", StatusCode.Ok)
    live(backend).flatMap(_.username("701")).map(assertEquals(_, "ripley"))
  }

  test("messageReactions sums the counts of all emoji, bots included") {
    val backend = stub
      .whenRequestMatches(_.uri.path.endsWith(List("messages", "1")))
      .thenRespondAdjust(
        """{"id":"1","reactions":[{"emoji":{"id":null,"name":"👍"},"count":101},
          |{"emoji":{"id":"55","name":"pepe"},"count":2}]}""".stripMargin,
        StatusCode.Ok
      )

    for
      gw    <- live(backend)
      count <- gw.messageReactions("1", "1")
    yield assertEquals(count, Some(103))
  }

  test("messageReactions is zero for a message without reactions") {
    val backend = stub
      .whenRequestMatches(_.uri.path.endsWith(List("messages", "1")))
      .thenRespondAdjust("""{"id":"1"}""", StatusCode.Ok)

    for
      gw    <- live(backend)
      count <- gw.messageReactions("1", "1")
    yield assertEquals(count, Some(0))
  }

  test("messageReactions is empty for a deleted message") {
    val backend = stub.whenAnyRequest.thenRespondNotFound()
    live(backend).flatMap(_.messageReactions("1", "1")).map(assertEquals(_, None))
  }

  test("messageReactions fails when Discord rejects the request for another reason") {
    val backend = stub.whenAnyRequest.thenRespondAdjust("", StatusCode.Forbidden)
    live(backend).flatMap(_.messageReactions("1", "1").attempt).map { result =>
      assert(result.isLeft)
    }
  }
