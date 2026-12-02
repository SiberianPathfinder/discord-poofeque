package poofeque.db

/**
 * Подключение к Postgres из переменных окружения `POSTGRES_*`.
 *
 * @param host
 *   хост (`POSTGRES_HOST`)
 * @param port
 *   порт (`POSTGRES_PORT`), по умолчанию 5432
 * @param database
 *   база (`POSTGRES_DB`)
 * @param user
 *   пользователь (`POSTGRES_USER`)
 * @param password
 *   пароль (`POSTGRES_PASSWORD`)
 */
final case class DatabaseConfig(
    host: String,
    port: Int,
    database: String,
    user: String,
    password: String
)
