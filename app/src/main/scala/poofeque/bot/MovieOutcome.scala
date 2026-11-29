package poofeque.bot

/** Итог `/movie`. Одинаков для Discord-команды и `MovieService.Draw`. */
enum MovieOutcome:

  /** Под тегом нет постов с реакциями, тег не менялся, анонса нет. */
  case NoFilms

  /** Фильм выбран, тег его треда заменён, анонс опубликован. */
  case Published(movie: MovieChance)

  /** Фильм выбран, но заменить тег не удалось, поэтому анонс не опубликован. */
  case RetagFailed(movie: MovieChance)
