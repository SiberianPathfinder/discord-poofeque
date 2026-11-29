# discord-poofeque

Discord-бот для одного сервера на Scala 3 и cats-effect.

## Модули

- `discord-client` — клиент Discord: Gateway (WebSocket) и REST. О боте ничего не знает.
- `app` — сам бот: команды, `DiscordGateway` поверх клиента, HTTP, точка входа `poofeque.Main`.

`sbt assembly` в корне собирает бота в `target/app.jar`.
