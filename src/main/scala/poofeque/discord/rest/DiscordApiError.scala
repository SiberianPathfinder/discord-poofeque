package poofeque.discord.rest

/**
 * Ошибки вызова Discord REST API. Наследует [[Exception]], чтобы поднимать её в `F` через
 * `MonadThrow`; тип при этом остаётся ADT, а не строкой.
 */
enum DiscordApiError extends Exception:

  /** Discord ответил ошибкой: статус и тело ответа. */
  case Rejected(status: Int, body: String)

  /** Запрос не дошёл до Discord или ответ не удалось прочитать. */
  case Transport(cause: Throwable)

  /**
   * Причина видна в логе как `Caused by`: сама ошибка не передаёт её в конструктор [[Exception]].
   */
  override def getCause: Throwable = this match
    case Transport(cause) => cause
    case Rejected(_, _)   => null

  override def getMessage: String = this match
    case Rejected(status, body) => s"Discord rejected the request: $status $body"
    case Transport(cause)       => s"Discord transport failure: ${cause.getMessage}"
