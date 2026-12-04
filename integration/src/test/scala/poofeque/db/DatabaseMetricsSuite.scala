package poofeque.db

import cats.effect.IO
import io.opentelemetry.api.common.AttributeKey
import munit.CatsEffectSuite
import org.typelevel.otel4s.oteljava.testkit.metrics.MetricsTestkit
import poofeque.bot.{Cinemawatching, MovieChance, MoviePost}
import scala.jdk.CollectionConverters.*

/** Дашборд БД делит метрику skunk по `db.query.summary`: у каждого запроса бота она своя. */
class DatabaseMetricsSuite extends CatsEffectSuite:

  private val Summary = AttributeKey.stringKey("db.query.summary")

  private val alien  = MoviePost("1", "Alien", "701", "user701", List("200"), 3)
  private val chance = MovieChance("1", "Alien", "701", "user701", 3, 1.0)

  test("every query of the bot records its summary in db.client.operation.duration") {
    MetricsTestkit.inMemory[IO]().use { testkit =>
      Postgres.empty(testkit.meterProvider).use { sessions =>
        val store = SkunkMovieStore[IO](sessions)
        for
          _       <- sessions.use(Migrations[IO](Migrations.All, Postgres.NoLogger).run)
          _       <- store.sync(List(alien))
          _       <- store.tagged("200")
          _       <- store.record(Cinemawatching("200", chance, List(chance), "502", Set()))
          metrics <- testkit.collectMetrics
        yield
          val summaries = metrics
            .filter(_.getName == "db.client.operation.duration")
            .flatMap(_.getHistogramData.getPoints.asScala)
            .flatMap(p => Option(p.getAttributes.get(Summary)))
            .toSet
          assertEquals(
            summaries,
            Set(
              "lock migrations",
              "create schema_migrations",
              "select migrations",
              "migration script",
              "insert migration",
              "upsert movies",
              "mark removed movies",
              "select tagged movies",
              "insert cinemawatchings",
              "insert cinemawatching_candidates",
              "retag movie"
            )
          )
      }
    }
  }
