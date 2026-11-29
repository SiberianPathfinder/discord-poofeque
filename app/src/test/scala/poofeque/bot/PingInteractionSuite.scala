package poofeque.bot

import munit.CatsEffectSuite
import poofeque.bot.discord.FakeDiscordGateway
import poofeque.discord.Interaction

class PingInteractionSuite extends CatsEffectSuite:

  test("command is named ping") {
    FakeDiscordGateway.create(Nil).map { gw =>
      assertEquals(PingInteraction(gw).command.name, "ping")
    }
  }

  test("replies pong with a rocket") {
    val event = Interaction("1", "token-1", Some("123"), "ping")
    for
      gw   <- FakeDiscordGateway.create(Nil)
      _    <- PingInteraction(gw).handle(event)
      reps <- gw.replies.get
    yield assertEquals(reps, List(event -> "pong 🚀"))
  }
