package poofeque.discord.gateway

import cats.effect.IO
import cats.effect.std.Random
import munit.CatsEffectSuite
import org.typelevel.log4cats.LoggerFactory
import org.typelevel.log4cats.slf4j.Slf4jFactory
import org.typelevel.otel4s.metrics.Meter
import org.typelevel.otel4s.oteljava.testkit.metrics.MetricsTestkit
import poofeque.discord.Metrics
import poofeque.discord.{Inbound, Interaction}

class DiscordGatewayClientSuite extends CatsEffectSuite:

  private given LoggerFactory[IO] = Slf4jFactory.create[IO]
  private given Meter[IO]         = Meter.noop[IO]

  private val fatal = GatewayFrame.Closed(4004)

  private val hello = GatewayFrame.Text("""{"op":10,"d":{"heartbeat_interval":60000}}""")

  private val ready = GatewayFrame.Text(
    """{"op":0,"s":1,"t":"READY","d":{"session_id":"s1","resume_gateway_url":"wss://resume.test"}}"""
  )

  private val interaction = GatewayFrame.Text(
    """{"op":0,"s":2,"t":"INTERACTION_CREATE","d":{"id":"77","token":"abc","type":2,"guild_id":"123","data":{"name":"ping"}}}"""
  )

  private def client(fake: FakeGateway): IO[DiscordGatewayClient[IO]] =
    Random.scalaUtilRandom[IO].flatMap { random =>
      DiscordGatewayClient.create[IO](fake.open, "tok", IO.unit, random)
    }

  test("identifies after hello") {
    for
      fake <- FakeGateway.create(List(List(hello, fatal)))
      c    <- client(fake)
      _    <- c.interactions.compile.drain
      sent <- fake.sent.get
    yield
      assertEquals(sent.size, 1)
      assert(sent.head.contains("\"op\":2"))
      assert(sent.head.contains("\"token\":\"tok\""))
      assert(sent.head.contains("\"intents\":1"))
  }

  test("emits slash command interactions") {
    for
      fake <- FakeGateway.create(List(List(hello, ready, interaction, fatal)))
      c    <- client(fake)
      got  <- c.interactions.compile.toList
    yield assertEquals(got, List(Inbound.Command(Interaction("77", "abc", Some("123"), "ping"))))
  }

  test("answers a heartbeat request with the last sequence number") {
    val request = GatewayFrame.Text("""{"op":1,"d":null}""")
    for
      fake <- FakeGateway.create(List(List(hello, ready, request, fatal)))
      c    <- client(fake)
      _    <- c.interactions.compile.drain
      sent <- fake.sent.get
    yield assertEquals(sent.last, """{"op":1,"d":1}""")
  }

  test("resumes the session after a reconnect request") {
    val reconnect = GatewayFrame.Text("""{"op":7,"d":null}""")
    for
      fake   <- FakeGateway.create(List(List(hello, ready, reconnect), List(hello, fatal)))
      c      <- client(fake)
      _      <- c.interactions.compile.drain
      sent   <- fake.sent.get
      opened <- fake.opened.get
    yield
      assertEquals(sent.last, """{"op":6,"d":{"token":"tok","session_id":"s1","seq":1}}""")
      assertEquals(opened.last.toString, "wss://resume.test/?v=10&encoding=json")
  }

  test("identifies again after a non-resumable invalid session") {
    val invalid = GatewayFrame.Text("""{"op":9,"d":false}""")
    for
      fake <- FakeGateway.create(List(List(hello, ready, invalid), List(hello, fatal)))
      c    <- client(fake)
      _    <- c.interactions.compile.drain
      sent <- fake.sent.get
    yield assertEquals(sent.count(_.contains("\"op\":2")), 2)
  }

  test("stops on a fatal close code without reconnecting") {
    for
      fake   <- FakeGateway.create(List(List(hello, GatewayFrame.Closed(4014)), List(hello, fatal)))
      c      <- client(fake)
      _      <- c.interactions.compile.drain
      opened <- fake.opened.get
    yield assertEquals(opened.size, 1)
  }

  test("masks bot and interaction tokens in logged frames") {
    assertEquals(
      DiscordGatewayClient.redact("""{"op":6,"d":{"token":"tok","session_id":"s1","seq":1}}"""),
      """{"op":6,"d":{"token":"<redacted>","session_id":"s1","seq":1}}"""
    )
    assertEquals(
      DiscordGatewayClient.redact(
        """{"t":"INTERACTION_CREATE","d":{"id":"77", "token" : "abc"}}"""
      ),
      """{"t":"INTERACTION_CREATE","d":{"id":"77", "token":"<redacted>"}}"""
    )
  }

  test("counts closed connections by outcome") {
    MetricsTestkit.inMemory[IO]().use { testkit =>
      for
        meter <- testkit.meterProvider.get("test")
        fake <- FakeGateway.create(List(List(hello, GatewayFrame.Closed(4000)), List(hello, fatal)))
        c    <- Random.scalaUtilRandom[IO].flatMap { random =>
          given Meter[IO] = meter
          DiscordGatewayClient.create[IO](fake.open, "tok", IO.unit, random)
        }
        _       <- c.interactions.compile.drain
        metrics <- testkit.collectMetrics
      yield assertEquals(
        Metrics.sums(metrics, "discord.gateway.disconnects"),
        Map(
          Map("discord.gateway.outcome" -> "resume") -> 1L,
          Map("discord.gateway.outcome" -> "fatal")  -> 1L
        )
      )
    }
  }
