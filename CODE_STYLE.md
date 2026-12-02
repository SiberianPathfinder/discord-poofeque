# Конвенции кода

Этот документ обязателен для всего Scala-кода в репозитории, включая тесты. Стиль форматирования задаёт `.scalafmt.conf`, здесь описаны правила, которые форматтер не проверяет.

## 1. Tagless final

Код бизнес-логики и обработчики пишутся против абстрактного `F[_]`, а не против `IO`.

- Ограничения на `F` минимальны: `Applicative`, `Monad`, `MonadThrow` или `Async`, что реально нужно.
- `IO` появляется только в точке входа (`Main`), в реализациях адаптеров (клиент Discord, HTTP) и в тестах.
- Логгер тоже абстрактный: `Logger[F]`.
- Зависимости передаются в конструктор, а не берутся из глобального состояния.

```scala
// Правильно
final class PingInteraction[F[_]](gateway: DiscordGateway[F]) extends SlashInteraction[F]

// Неправильно: бизнес-логика привязана к IO
final class PingInteraction(gateway: DiscordGateway[IO]) extends SlashInteraction[IO]
```

## 2. Один класс — один бизнес-кейс

Каждый класс или объект отвечает за одну вещь. Это либо **модель** (данные с полями), либо **функция / сценарий** (поведение с зависимостями). Смешивать их нельзя.

- **Модель**: `final case class` или `enum`. Только поля и чистые производные значения. Не делает I/O, не обращается к внешним сервисам, не хранит зависимости.
- **Сценарий** (use case, обработчик): класс с зависимостями в конструкторе и одним публичным методом, который выполняет бизнес-кейс. Не хранит данные предметной области в полях.

```scala
// Модель
final case class SlashCommand(name: String, description: String)

// Сценарий: один кейс, один публичный метод
final class PingInteraction[F[_]](gateway: DiscordGateway[F]) extends SlashInteraction[F]:
  val command: SlashCommand = SlashCommand("ping", "Ответить pong")
  def handle(interaction: Interaction): F[Unit] = gateway.reply(interaction, "pong 🚀")
```

Если класс начинает решать две задачи (например, разбор конфига и его валидацию плюс запуск сервиса), его нужно разделить.

## 3. Типизированные ошибки

Ошибки оформляются как значения, а не как исключения.

- В чистом коде ошибки возвращаются через `Either[E, A]` или `ValidatedNel[E, A]`, где `E` — типизированный ADT.
- Тип ошибки — `sealed trait` с case-классами (или `enum`) в том же пакете, что и сценарий. Строки (`Either[String, _]`) как тип ошибки не используются.
- В `F[_]` ошибки поднимаются через `ApplicativeError`/`MonadThrow` тоже типизированными значениями, а не `RuntimeException`.
- Исключения (`throw`, `require`, `assert`, `IllegalArgumentException`) не используются для бизнес-правил и валидации. Допустимы только для ошибок программиста, которые нельзя выразить типом.
- `throw new` и `try`/`catch`/`finally` не используются. Ошибка поднимается через `raiseError`, перехватывается через `attempt`, `handleErrorWith` или `recover`, освобождение ресурсов — через `Resource` или `guarantee`.
- Код, который может бросить исключение (Java-API, парсинг), оборачивается в `Sync[F].delay` или `Either.catchNonFatal`, а не в `try`.

```scala
// Правильно
enum BotError:
  case MissingVariable(name: String)
  case DuplicateCommand(names: List[String])

// Неправильно
require(names.distinct.size == names.size, s"Duplicate command names: $names")
```

## 4. Импорты

- Импорт только того, что используется. Неиспользуемые импорты — ошибка сборки (уже предупреждение компилятора).
- Не использовать `import cats.syntax.all.*` и другие широкие пакеты-агрегаторы. Импортировать конкретный пакет синтаксиса: `import cats.syntax.option.*`, `import cats.syntax.either.*`.
- Wildcard-импорт допустим только для DSL и implicits, которые библиотека задаёт как идиому (например, `org.http4s.dsl.io.*`, `org.http4s.implicits.*`). Все остальные импорты перечисляются явно или берутся по конкретному пакету.

## 5. Тесты

- Тесты следуют тем же правилам: сценарии тестируются через фейки `DiscordGateway[IO]`, `MovieStore[IO]` и т.п., без сети.
- SQL проверяется на настоящем Postgres из Testcontainers (`poofeque.db.Postgres`), а не на фейках. Такие тесты, как и любые другие, которым нужен Docker, живут в модуле `integration`, а не рядом с кодом.
- Проверка ошибок — через типизированный результат (`assertEquals(result, Left(BotError.…))`), а не через `intercept` на исключение.

## 6. Сравнение значений

- Сравнение через `==` и `!=` не используется. Вместо них `===` и `=!=` из cats, которые требуют `Eq[A]` и проверяются компилятором.
- Импорт `import cats.syntax.eq.*` добавляется в каждый файл, где есть сравнение.
- `Eq` для своих типов выводится через `derives Eq` (enum и case class) или задаётся явно.

```scala
// Правильно
if names.distinct.size === names.size then ...
if kind =!= ApplicationCommand then ...

// Неправильно
if names.distinct.size == names.size then ...
```

## 7. Время, случайность и консоль

Время, случайные значения и вывод в консоль — эффекты. Они берутся из type class'ов cats-effect, чтобы код оставался в `F[_]` и подменялся в тестах.

| Вместо | Использовать |
|---|---|
| `Instant.now`, `System.currentTimeMillis`, `System.nanoTime` | `Clock[F].realTimeInstant`, `Clock[F].realTime`, `Clock[F].monotonic` |
| `UUID.randomUUID` | `UUIDGen[F].randomUUID` |
| `ThreadLocalRandom`, `scala.util.Random` | `cats.effect.std.Random[F]`, переданный в конструктор |
| `System.err.println`, `println` | `Console[F].errorln`, `Console[F].println`; для логов — `Logger[F]` |

```scala
// Правильно
final class MovieDraw[F[_]: Monad](random: Random[F]):
  def point: F[Double] = random.nextDouble

// Неправильно: побочный эффект вне F, в тестах не подменить
def point: Double = ThreadLocalRandom.current().nextDouble()
```
