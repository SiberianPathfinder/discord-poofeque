package poofeque.discord.rest

import cats.effect.{IO, Resource}
import munit.CatsEffectSuite
import org.http4s.client.Client
import org.http4s.{Method, Request, Response, Status, Uri}
import org.typelevel.otel4s.metrics.Meter
import org.typelevel.otel4s.oteljava.testkit.metrics.MetricsTestkit
import poofeque.discord.Metrics

class DiscordRestMetricsSuite extends CatsEffectSuite:

  private def template(path: String): String =
    DiscordRestMetrics.template(Uri.unsafeFromString(s"https://discord.com$path").path)

  test("replaces ids with {id} and drops the API prefix") {
    assertEquals(template("/api/v10/channels/42/messages/43"), "/channels/{id}/messages/{id}")
    assertEquals(
      template("/api/v10/applications/1/guilds/2/commands"),
      "/applications/{id}/guilds/{id}/commands"
    )
  }

  test("replaces interaction tokens with {token}") {
    assertEquals(
      template("/api/v10/interactions/77/aW50ZXJh.Y3Rpb24/callback"),
      "/interactions/{id}/{token}/callback"
    )
    assertEquals(
      template("/api/v10/webhooks/1/aW50ZXJh.Y3Rpb24/messages/@original"),
      "/webhooks/{id}/{token}/messages/@original"
    )
  }

  test("records duration by method, route template and status") {
    val server  = Client[IO](_ => Resource.pure(Response[IO](Status.TooManyRequests)))
    val request =
      Request[IO](Method.PATCH, Uri.unsafeFromString("https://discord.com/api/v10/channels/42"))
    MetricsTestkit.inMemory[IO]().use { testkit =>
      for
        meter  <- testkit.meterProvider.get("test")
        client <-
          given Meter[IO] = meter
          DiscordRestMetrics[IO](server)
        _       <- client.run(request).use_
        metrics <- testkit.collectMetrics
      yield assertEquals(
        Metrics.counts(metrics, "http.client.request.duration"),
        Map(
          Map(
            "http.request.method"       -> "PATCH",
            "url.template"              -> "/channels/{id}",
            "http.response.status_code" -> "429",
            "error.type"                -> "429"
          ) -> 1L
        )
      )
    }
  }
