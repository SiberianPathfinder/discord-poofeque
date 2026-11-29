package poofeque.discord.gateway

import io.circe.{ACursor, DecodingFailure, HCursor, Json}
import poofeque.discord.{AutocompleteRequest, Inbound, Interaction}

/** Разбор данных событий Gateway (`t`/`d` кадров op 0). */
object GatewayEvents:

  /** Тип interaction для slash-команд. */
  private val ApplicationCommand = 2

  /** Тип interaction для запроса подсказок при вводе опции. */
  private val ApplicationCommandAutocomplete = 4

  /** Из READY берём id сессии и адрес для Resume. */
  def ready(d: Json): Either[DecodingFailure, (String, String)] =
    val c = d.hcursor
    for
      sessionId <- c.get[String]("session_id")
      resumeUrl <- c.get[String]("resume_gateway_url")
    yield (sessionId, resumeUrl)

  /** Вызов команды или запрос подсказок. Остальные типы interaction возвращают `None`. */
  def interaction(d: Json): Either[DecodingFailure, Option[Inbound]] =
    val c = d.hcursor
    c.get[Int]("type").flatMap {
      case ApplicationCommand             => command(c).map(i => Some(Inbound.Command(i)))
      case ApplicationCommandAutocomplete => suggest(c).map(r => Some(Inbound.Suggest(r)))
      case _                              => Right(None)
    }

  private def command(c: HCursor): Either[DecodingFailure, Interaction] =
    for
      id      <- c.get[String]("id")
      token   <- c.get[String]("token")
      guildId <- c.get[Option[String]]("guild_id")
      name    <- c.downField("data").get[String]("name")
    yield Interaction(id, token, guildId, name, options(c.downField("data")))

  /** Запрос подсказок: опция, в которой печатают, и остальные опции вызова. */
  private def suggest(c: HCursor): Either[DecodingFailure, AutocompleteRequest] =
    for
      id      <- c.get[String]("id")
      token   <- c.get[String]("token")
      guildId <- c.get[Option[String]]("guild_id")
      data = c.downField("data")
      name    <- data.get[String]("name")
      focused <- focusedOption(data)
    yield AutocompleteRequest(
      id,
      token,
      guildId,
      name,
      focused._1,
      focused._2,
      options(data)
    )

  /** Опция с `focused: true` и введённый в неё текст. */
  private def focusedOption(data: ACursor): Either[DecodingFailure, (String, String)] =
    optionCursors(data)
      .find(_.get[Option[Boolean]]("focused").toOption.flatten.contains(true))
      .flatMap(stringOption)
      .toRight(DecodingFailure("no focused option", Nil))

  /**
   * Опции вызова по имени. Берём только строковые значения: текст и каналы приходят строкой (для
   * канала это id), числовые и прочие опции в бот пока не нужны.
   */
  private def options(data: ACursor): Map[String, String] =
    optionCursors(data).flatMap(stringOption).toMap

  private def optionCursors(data: ACursor): Vector[HCursor] =
    data
      .downField("options")
      .focus
      .flatMap(_.asArray)
      .getOrElse(Vector.empty)
      .map(_.hcursor)

  private def stringOption(c: HCursor): Option[(String, String)] =
    c.get[String]("name").flatMap(name => c.get[String]("value").map(name -> _)).toOption
