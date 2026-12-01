# discord-poofeque

Discord-бот для одного сервера на Scala 3 и cats-effect.

## Модули

- `discord-client` — клиент Discord: Gateway (WebSocket) и REST. О боте ничего не знает.
- `api` — контракт API бота в `.proto` и сгенерированный по нему код.
- `app` — сам бот: команды, `DiscordGateway` поверх клиента, HTTP, точка входа `poofeque.Main`.

`sbt assembly` в корне собирает бота в `target/app.jar`.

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
