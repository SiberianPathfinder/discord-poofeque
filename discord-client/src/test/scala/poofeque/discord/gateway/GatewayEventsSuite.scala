package poofeque.discord.gateway

import io.circe.parser.parse
import munit.FunSuite
import poofeque.discord.{AutocompleteRequest, Inbound, Interaction}

class GatewayEventsSuite extends FunSuite:

  test("interaction carries string option values by name") {
    val json = parse(
      """{"id":"77","token":"abc","type":2,"guild_id":"123",
        |"data":{"name":"movie","options":[
        |{"name":"forum","type":7,"value":"100"},
        |{"name":"tag","type":3,"value":"200"},
        |{"name":"count","type":4,"value":3}]}}""".stripMargin
    ).getOrElse(fail("bad json"))

    assertEquals(
      GatewayEvents.interaction(json),
      Right(
        Some(
          Inbound.Command(
            Interaction(
              "77",
              "abc",
              Some("123"),
              "movie",
              Map("forum" -> "100", "tag" -> "200")
            )
          )
        )
      )
    )
  }

  test("interaction without options has an empty map") {
    val json = parse(
      """{"id":"77","token":"abc","type":2,"guild_id":"123","data":{"name":"ping"}}"""
    ).getOrElse(fail("bad json"))

    assertEquals(
      GatewayEvents.interaction(json).map(_.collect { case Inbound.Command(i) => i.options }),
      Right(Some(Map.empty[String, String]))
    )
  }

  test("autocomplete request carries the focused option and the typed text") {
    val json = parse(
      """{"id":"77","token":"abc","type":4,"guild_id":"123",
        |"data":{"name":"movie","options":[
        |{"name":"forum","type":7,"value":"100"},
        |{"name":"tag","type":3,"value":"dra","focused":true}]}}""".stripMargin
    ).getOrElse(fail("bad json"))

    assertEquals(
      GatewayEvents.interaction(json),
      Right(
        Some(
          Inbound.Suggest(
            AutocompleteRequest(
              "77",
              "abc",
              Some("123"),
              "movie",
              "tag",
              "dra",
              Map("forum" -> "100", "tag" -> "dra")
            )
          )
        )
      )
    )
  }
