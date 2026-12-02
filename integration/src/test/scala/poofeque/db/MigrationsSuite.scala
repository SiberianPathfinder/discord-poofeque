package poofeque.db

import cats.effect.IO
import munit.{AnyFixture, CatsEffectSuite}
import org.typelevel.log4cats.noop.NoOpLogger
import skunk.codec.all.{int4, text}
import skunk.implicits.*

class MigrationsSuite extends CatsEffectSuite:

  private val db = ResourceSuiteLocalFixture("postgres", Postgres.empty())

  override def munitFixtures: Seq[AnyFixture[?]] = List(db)

  private val migrations = Migrations[IO](Migrations.All, NoOpLogger[IO])

  test("applies every migration once and records it") {
    db().use { s =>
      for
        first    <- migrations.run(s)
        second   <- migrations.run(s)
        recorded <- s.execute(
          sql"select version from schema_migrations order by version".query(int4)
        )
        tables <- s.execute(
          sql"""select table_name::text from information_schema.tables
                where table_schema = 'public' order by table_name""".query(text)
        )
      yield
        assertEquals(first, Migrations.All)
        assertEquals(second, Nil)
        assertEquals(recorded, Migrations.All.map(_.version))
        assertEquals(
          tables,
          List("cinemawatching_candidates", "cinemawatchings", "movies", "schema_migrations")
        )
    }
  }
