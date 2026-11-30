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

## Логи

Логи пишутся в консоль и, если заданы переменные `OTEL_*`, отправляются по OTLP через OpenTelemetry SDK (см. `.env.example`). Токены бота и interaction'ов в логах маскируются.

```sh
# Логи в локальный VictoriaLogs, интерфейс — http://localhost:9428/select/vmui
docker run --rm -p 9428:9428 victoriametrics/victoria-logs
OTEL_LOGS_EXPORTER=otlp \
OTEL_EXPORTER_OTLP_LOGS_ENDPOINT=http://localhost:9428/insert/opentelemetry/v1/logs \
sbt app/run
```
