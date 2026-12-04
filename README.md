# discord-poofeque

Discord-бот для одного сервера на Scala 3 и cats-effect.

## Модули

- `discord-client` — клиент Discord: Gateway (WebSocket) и REST. О боте ничего не знает.
- `api` — контракт API бота в `.proto` и сгенерированный по нему код.
- `app` — сам бот: команды, `DiscordGateway` поверх клиента, Postgres, HTTP, точка входа `poofeque.Main`.
- `integration` — интеграционные тесты бота, которым нужен Docker: SQL на настоящем Postgres из [Testcontainers](https://testcontainers.com).

`sbt assembly` в корне собирает бота в `target/app.jar`. `sbt test` в корне запускает тесты без Docker, `sbt integration/test` — интеграционные.

## Postgres

Бот хранит копию форума с фильмами и историю розыгрышей в Postgres (клиент [skunk](https://typelevel.org/skunk/)). Подключение задают переменные `POSTGRES_*` (см. `.env.example`).

- **Миграции** — SQL-файлы в [`app/src/main/resources/db/migration`](app/src/main/resources/db/migration), бот применяет их на старте одной транзакцией и записывает в `schema_migrations`. Новая миграция — новый файл `V<версия>__<имя>.sql` и строка в `Migrations.All`; применённые файлы не меняются.
- **Синхронизация форума** — полная: на старте бота и по `AdminService/SyncForum`. Розыгрыш форум не читает, поэтому видит посты и реакции на момент последней синхронизации: чтобы учесть свежие голоса, перед розыгрышем вызовите `SyncForum`.
- **Таблицы**: `movies` — посты форума (пропавшие с форума помечаются `removed_at`), `cinemawatchings` — состоявшиеся розыгрыши со стратегией (`simple` до перехода на авторов, `authors` после), `cinemawatching_candidates` — все кандидаты каждого розыгрыша с реакциями и шансом.
- **Розыгрыш** — стратегия `authors` (описание в [`movie.proto`](api/src/main/protobuf/poofeque/v1/movie.proto)): сначала автор, потом его фильм. Теги в счётчиках авторов не участвуют, круг идёт по всему форуму. Счётчики не хранятся отдельно, а восстанавливаются из `cinemawatchings`: в каждом розыгрыше `authors` записаны авторы, у которых после него остались непросмотренные фильмы (`remaining_authors`).

## API

Бот слушает порт 8080:

- `GET /health` отвечает `ok` для health check Docker;
- сервисы из [`api/src/main/protobuf`](api/src/main/protobuf) работают по [протоколу Connect](https://connectrpc.com/docs/protocol/). Документация — комментарии в `.proto`.

Каждый метод — `POST /<пакет>.<Сервис>/<Метод>` с телом JSON (`Content-Type: application/json`) или protobuf (`application/proto`). Поля в JSON — в camelCase, id Discord — строки. Ошибки приходят с HTTP-статусом и кодом Connect в теле, например `{"code": "invalid_argument", "message": "tag_id is required"}`.

```sh
# Розыгрыш фильма под тегом; канал и тег замены — из конфига
curl -s localhost:8080/poofeque.v1.MovieService/Draw \
  -H 'Content-Type: application/json' -d '{"tagId": "123"}'

# Кандидаты с шансами, без розыгрыша
curl -s localhost:8080/poofeque.v1.MovieService/Preview \
  -H 'Content-Type: application/json' -d '{"tagId": "123"}'

# Тестовый прогон без Discord и истории: загрузить пул, выбирать по одному, очистить.
# Стратегия по умолчанию — simple, прежний розыгрыш по реакциям; authors — как в Draw, но с
# чистыми счётчиками.
curl -s localhost:8080/poofeque.v1.MovieTrialService/Load \
  -H 'Content-Type: application/json' -d '{"tagId": "123"}'
curl -s localhost:8080/poofeque.v1.MovieTrialService/Load \
  -H 'Content-Type: application/json' -d '{"tagId": "123", "authors": {"decay": 0.5}}'
curl -s localhost:8080/poofeque.v1.MovieTrialService/Pick \
  -H 'Content-Type: application/json' -d '{}'
curl -s localhost:8080/poofeque.v1.MovieTrialService/Void \
  -H 'Content-Type: application/json' -d '{}'

# Перечитать форум в БД, например перед розыгрышем
curl -s localhost:8080/poofeque.v1.AdminService/SyncForum \
  -H 'Content-Type: application/json' -d '{}'

# Уровень логгера до рестарта
curl -s localhost:8080/poofeque.v1.AdminService/SetLogLevel \
  -H 'Content-Type: application/json' -d '{"logger": "poofeque", "level": "LOG_LEVEL_INFO"}'
```

Авторизации нет: порт не должен быть доступен снаружи.

`.proto` проверяет [buf](https://buf.build): `buf lint` и `buf breaking --against '.git#branch=main'`.

## Логи и метрики

Логи пишутся в консоль. Логи и метрики отправляются по OTLP через OpenTelemetry SDK, если заданы переменные `OTEL_*` (см. `.env.example`), иначе никуда не уходят. Токены бота и interaction'ов в логах маскируются.

Метрики, кроме стандартных метрик JVM (`jvm.*`) и рантайма cats-effect (`cats.effect.runtime.*`):

| Метрика | Тип | Атрибуты |
|---|---|---|
| `http.client.request.duration` | гистограмма, с | `http.request.method`, `url.template` (`/channels/{id}/messages`), `http.response.status_code`, `error.type` |
| `discord.gateway.heartbeat.latency` | гистограмма, с | — |
| `discord.gateway.disconnects` | счётчик | `discord.gateway.outcome`: `resume`, `reidentify`, `fatal`, `error` |
| `poofeque.movie.draw.duration` | гистограмма, с | `outcome`: `published`, `no_films`, `retag_failed`, `error` |
| `db.client.operation.duration` | гистограмма, с | запросы к Postgres, semconv БД от skunk: `db.query.summary` (подпись запроса в коде, например `upsert movies`; у BEGIN, COMMIT и сброса сессии пула её нет), `skunk.operation.name`, `error.type` (SQLSTATE) |

```sh
# Логи в локальный VictoriaLogs (интерфейс — http://localhost:9428/select/vmui),
# метрики в VictoriaMetrics (http://localhost:8428/vmui)
docker run --rm -d -p 9428:9428 victoriametrics/victoria-logs
docker run --rm -d -p 8428:8428 victoriametrics/victoria-metrics -opentelemetry.usePrometheusNaming
OTEL_LOGS_EXPORTER=otlp \
OTEL_EXPORTER_OTLP_LOGS_ENDPOINT=http://localhost:9428/insert/opentelemetry/v1/logs \
OTEL_METRICS_EXPORTER=otlp \
OTEL_EXPORTER_OTLP_METRICS_ENDPOINT=http://localhost:8428/opentelemetry/v1/metrics \
sbt app/run
```
