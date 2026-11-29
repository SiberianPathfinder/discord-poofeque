package poofeque.bot

import cats.syntax.eq.*
import cats.effect.IO
import munit.CatsEffectSuite
import org.typelevel.log4cats.LoggerFactory
import org.typelevel.log4cats.slf4j.Slf4jFactory
import poofeque.discord.rest.DiscordApiError
import poofeque.bot.discord.{DiscordGateway, FakeDiscordGateway}
import poofeque.discord.{Interaction, SlashCommand}

class PoofequeBotSuite extends CatsEffectSuite:

  private given LoggerFactory[IO] = Slf4jFactory.create[IO]

  private def event(id: String, command: String) =
    Interaction(id, s"token-$id", Some("123"), command)

  private def bot(
      gw: DiscordGateway[IO],
      handlers: SlashInteraction[IO]*
  ): IO[PoofequeBot[IO]] =
    PoofequeBot.create[IO](gw, "123", handlers.toList).map(_.getOrElse(fail("bot creation failed")))

  test("registers handler commands in the configured guild") {
    for
      gw   <- FakeDiscordGateway.create(Nil)
      b    <- bot(gw, PingInteraction(gw))
      _    <- b.run
      regs <- gw.registrations.get
    yield assertEquals(regs, List("123" -> List(SlashCommand("ping", "Ответить pong"))))
  }

  test("dispatches each interaction to its handler") {
    val ping = event("1", "ping")
    for
      gw   <- FakeDiscordGateway.create(List(ping))
      b    <- bot(gw, PingInteraction(gw))
      _    <- b.run
      reps <- gw.replies.get
    yield assertEquals(reps, List(ping -> "pong 🚀"))
  }

  test("ignores interactions without a handler") {
    for
      gw   <- FakeDiscordGateway.create(List(event("2", "unknown")))
      b    <- bot(gw, PingInteraction(gw))
      _    <- b.run
      reps <- gw.replies.get
    yield assertEquals(reps, Nil)
  }

  test("keeps handling interactions after a handler fails") {
    val first  = event("3", "ping")
    val second = event("4", "ping")
    for
      gw <- FakeDiscordGateway.create(List(first, second))
      failing = new SlashInteraction[IO]:
        val command                = SlashCommand("ping", "fails on first call")
        def handle(i: Interaction) =
          if i.id === "3" then IO.raiseError(DiscordApiError.Rejected(500, "boom"))
          else gw.reply(i, "pong 🚀")
      b    <- bot(gw, failing)
      _    <- b.run
      reps <- gw.replies.get
    yield assertEquals(reps, List(second -> "pong 🚀"))
  }

  test("create returns DuplicateCommand for repeated names") {
    for
      gw     <- FakeDiscordGateway.create(Nil)
      result <- PoofequeBot.create[IO](gw, "123", List(PingInteraction(gw), PingInteraction(gw)))
    yield assertEquals(result.map(_ => ()), Left(BotError.DuplicateCommand(List("ping"))))
  }
