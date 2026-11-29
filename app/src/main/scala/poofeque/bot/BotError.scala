package poofeque.bot

/** Ошибки сборки бота. */
enum BotError:
  case DuplicateCommand(names: List[String])
