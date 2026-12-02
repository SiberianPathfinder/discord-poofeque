package poofeque.discord.rest

import cats.syntax.eq.*
import cats.effect.IO
import munit.CatsEffectSuite
import sttp.client4.impl.cats.CatsMonadAsyncError
import sttp.client4.testing.BackendStub
import sttp.model.{StatusCode, Uri}

class DiscordRestClientSuite extends CatsEffectSuite:

  private val token   = "tok"
  private val baseUri = Uri.unsafeParse(DiscordEndpoints.baseUrl)

  private def stub: BackendStub[IO] = BackendStub(new CatsMonadAsyncError[IO])

  private def client(backend: BackendStub[IO]) =
    DiscordRestClient[IO](backend, token, baseUri)

  test("registerCommands sends the bot token and parses the response") {
    val backend = stub
      .whenRequestMatches(req =>
        req.method.method === "PUT" &&
          req.uri.path === List("api", "v10", "applications", "42", "guilds", "123", "commands") &&
          req.headers.exists(h => h.name === "Authorization" && h.value === s"Bot $token")
      )
      .thenRespondAdjust("""[{"id":"1","name":"ping"}]""", StatusCode.Ok)

    client(backend)
      .registerCommands(
        "42",
        "123",
        List(CommandDefinition("ping", "Ответить pong", CommandDefinition.ChatInput))
      )
      .map(assertEquals(_, Right(List(RegisteredCommand("1", "ping")))))
  }

  test("registerCommands maps a Discord error to Rejected") {
    val backend = stub.whenAnyRequest
      .thenRespondAdjust("""{"message":"401: Unauthorized"}""", StatusCode.Unauthorized)

    client(backend)
      .registerCommands("42", "123", Nil)
      .map {
        case Left(DiscordApiError.Rejected(401, _)) => ()
        case other                                  => fail(s"unexpected result: $other")
      }
  }

  test("createInteractionResponse succeeds on 204") {
    val backend = stub
      .whenRequestMatches(req =>
        req.method.method === "POST" &&
          req.uri.path === List("api", "v10", "interactions", "77", "abc", "callback")
      )
      .thenRespondWithCode(StatusCode.NoContent)

    client(backend)
      .createInteractionResponse("77", "abc", InteractionResponse.message("pong 🚀"))
      .map(assertEquals(_, Right(())))
  }

  test("createInteractionResponse maps an unmatched request to Rejected") {
    client(stub.whenAnyRequest.thenRespondNotFound())
      .createInteractionResponse("77", "abc", InteractionResponse.message("pong 🚀"))
      .map {
        case Left(DiscordApiError.Rejected(404, _)) => ()
        case other                                  => fail(s"unexpected result: $other")
      }
  }

  test("editOriginalResponse patches the original interaction message") {
    val backend = stub
      .whenRequestMatches(req =>
        req.method.method === "PATCH" &&
          req.uri.path === List("api", "v10", "webhooks", "42", "abc", "messages", "@original")
      )
      .thenRespondAdjust("{}", StatusCode.Ok)

    client(backend)
      .editOriginalResponse("42", "abc", "done")
      .map(assertEquals(_, Right(())))
  }

  test("createMessage posts to the channel with the bot token") {
    val backend = stub
      .whenRequestMatches(req =>
        req.method.method === "POST" &&
          req.uri.path === List("api", "v10", "channels", "300", "messages") &&
          req.headers.exists(h => h.name === "Authorization" && h.value === s"Bot $token")
      )
      .thenRespondAdjust("{}", StatusCode.Ok)

    client(backend)
      .createMessage("300", "hello")
      .map(assertEquals(_, Right(())))
  }

  test("archivedThreads decodes the page and its archive timestamp") {
    val body =
      """{"threads":[{"id":"2","parent_id":"100","name":"Brazil","owner_id":"700",
        |"applied_tags":["200"],"thread_metadata":{"archived":true,"archive_timestamp":"2026-01-02T00:00:00Z"}}],
        |"has_more":true}""".stripMargin
    val backend = stub
      .whenRequestMatches(req =>
        req.uri.path === List("api", "v10", "channels", "100", "threads", "archived", "public")
      )
      .thenRespondAdjust(body, StatusCode.Ok)

    client(backend)
      .archivedThreads("100", None, 100)
      .map {
        case Right(ThreadListing(List(thread), true)) =>
          assertEquals(thread.id, "2")
          assertEquals(thread.ownerId, "700")
          assertEquals(thread.appliedTags, List("200"))
          assertEquals(thread.archiveTimestamp, Some("2026-01-02T00:00:00Z"))
        case other => fail(s"unexpected result: $other")
      }
  }

  test("archivedThreads reports a body that is not JSON as Transport") {
    client(stub.whenAnyRequest.thenRespondAdjust("<html>", StatusCode.Ok))
      .archivedThreads("100", None, 100)
      .map {
        case Left(DiscordApiError.Transport(_)) => ()
        case other                              => fail(s"unexpected result: $other")
      }
  }

  test("createAutocompleteResponse posts the choices to the interaction callback") {
    val backend = stub
      .whenRequestMatches(req =>
        req.method.method === "POST" &&
          req.uri.path === List("api", "v10", "interactions", "78", "abc", "callback")
      )
      .thenRespondWithCode(StatusCode.NoContent)

    client(backend)
      .createAutocompleteResponse("78", "abc", List(AutocompleteChoice("Драма", "200")))
      .map(assertEquals(_, Right(())))
  }

  test("editThread patches the thread tags and unarchives it") {
    val backend = stub
      .whenRequestMatches(req =>
        req.method.method === "PATCH" &&
          req.uri.path === List("api", "v10", "channels", "2") &&
          req.headers.exists(h => h.name === "Authorization" && h.value === s"Bot $token")
      )
      .thenRespondAdjust("{}", StatusCode.Ok)

    client(backend)
      .editThread("2", ThreadTagsUpdate(List("202"), archived = false))
      .map(assertEquals(_, Right(())))
  }

  test("channel decodes the forum tags") {
    val body =
      """{"id":"100","type":15,"available_tags":[{"id":"200","name":"Драма","moderated":false}]}"""
    val backend = stub
      .whenRequestMatches(req => req.uri.path === List("api", "v10", "channels", "100"))
      .thenRespondAdjust(body, StatusCode.Ok)

    client(backend)
      .channel("100")
      .map {
        case Right(ChannelInfo(List(ChannelTag("200", "Драма")))) => ()
        case other => fail(s"unexpected result: $other")
      }
  }

  test("user decodes the username with the bot token") {
    val body    = """{"id":"701","username":"ripley","global_name":"Ellen","discriminator":"0"}"""
    val backend = stub
      .whenRequestMatches(req =>
        req.uri.path === List("api", "v10", "users", "701") &&
          req.headers.exists(h => h.name === "Authorization" && h.value === s"Bot $token")
      )
      .thenRespondAdjust(body, StatusCode.Ok)

    client(backend).user("701").map(assertEquals(_, Right(DiscordUser("701", "ripley"))))
  }
