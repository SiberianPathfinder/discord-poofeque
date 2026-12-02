package poofeque.db

import cats.effect.{IO, Resource}
import org.testcontainers.containers.GenericContainer
import org.testcontainers.containers.wait.strategy.Wait
import org.testcontainers.utility.DockerImageName
import org.typelevel.otel4s.metrics.MeterProvider
import org.typelevel.otel4s.trace.TracerProvider
import skunk.Session

/** Postgres в Docker для тестов SQL. Нужен запущенный Docker. */
object Postgres:

  /** Та же мажорная версия, что в проде. */
  private val Image = DockerImageName.parse("postgres:18")

  private val Port = 5432

  final private class Container extends GenericContainer[Container](Image)

  private given TracerProvider[IO] = TracerProvider.noop[IO]

  /** Пустая БД на время ресурса и пул сессий к ней. Метрики skunk уходят в `meters`. */
  def empty(
      meters: MeterProvider[IO] = MeterProvider.noop[IO]
  ): Resource[IO, Resource[IO, Session[IO]]] =
    given MeterProvider[IO] = meters
    for
      container <- Resource.make(IO.blocking(start()))(c => IO.blocking(c.stop()))
      sessions  <- Database.sessions[IO](
        DatabaseConfig(container.getHost, container.getMappedPort(Port), "test", "test", "test")
      )
    yield sessions

  /** БД со всеми миграциями. */
  val migrated: Resource[IO, Resource[IO, Session[IO]]] =
    empty().evalTap(_.use(Migrations[IO](Migrations.All, NoLogger).run))

  val NoLogger = org.typelevel.log4cats.noop.NoOpLogger[IO]

  private def start(): Container =
    val container = Container()
      .withEnv("POSTGRES_DB", "test")
      .withEnv("POSTGRES_USER", "test")
      .withEnv("POSTGRES_PASSWORD", "test")
      .withExposedPorts(Port)
      // Postgres пишет это дважды: после временного сервера initdb и после настоящего
      .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*\\s", 2))
    container.start()
    container
