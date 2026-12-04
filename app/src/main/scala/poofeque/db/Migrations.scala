package poofeque.db

import cats.effect.Sync
import cats.syntax.eq.*
import cats.syntax.flatMap.*
import cats.syntax.foldable.*
import cats.syntax.functor.*
import org.typelevel.log4cats.Logger
import skunk.{Command, Query, Session, Void}
import skunk.codec.all.{int4, text}
import skunk.implicits.*

/** Миграция схемы: SQL-скрипт `db/migration/V<version>__<name>.sql` из ресурсов. */
final case class Migration(version: Int, name: String):
  def resource: String = s"db/migration/V${version}__$name.sql"

/**
 * Применяет миграции, которых ещё нет в БД, и записывает их в `schema_migrations`. Все миграции
 * идут одной транзакцией под advisory lock: при ошибке схема не меняется, а два бота не мигрируют
 * одновременно. Уже применённые скрипты не перечитываются, поэтому их нельзя менять.
 */
final class Migrations[F[_]: Sync](migrations: List[Migration], logger: Logger[F]):

  /** Возвращает применённые сейчас миграции. */
  def run(session: Session[F]): F[List[Migration]] =
    session.transaction.surround {
      for
        _       <- session.executeDiscard(Migrations.Lock)
        _       <- session.execute(Migrations.CreateTable)
        applied <- session.execute(Migrations.Applied)
        pending = migrations.filterNot(m => applied.exists(_ === m.version))
        _ <- pending.traverse_(apply(session, _))
        _ <- logger.info(s"db: ${pending.size} migrations applied, ${applied.size} were already")
      yield pending
    }

  private def apply(session: Session[F], migration: Migration): F[Unit] =
    for
      script <- fs2.io
        .readClassLoaderResource[F](migration.resource)
        .through(fs2.text.utf8.decode)
        .compile
        .string
      _ <- session.executeDiscard(sql"#$script".command.withQuerySummary("migration script"))
      _ <- session.execute(Migrations.Insert)((migration.version, migration.name))
      _ <- logger.info(s"db: applied ${migration.resource}")
    yield ()

object Migrations:

  /** Миграции по возрастанию версии. Новая миграция — новый файл и строка здесь. */
  val All: List[Migration] = List(
    Migration(1, "movies"),
    Migration(2, "author_names"),
    Migration(3, "cinemawatching_strategy")
  )

  private val Lock: Command[Void] =
    sql"select pg_advisory_xact_lock(hashtext('poofeque.migrations'))".command
      .withQuerySummary("lock migrations")

  private val CreateTable: Command[Void] =
    sql"""create table if not exists schema_migrations (
            version    integer primary key,
            name       text not null,
            applied_at timestamptz not null default now()
          )""".command.withQuerySummary("create schema_migrations")

  private val Applied: Query[Void, Int] =
    sql"select version from schema_migrations".query(int4).withQuerySummary("select migrations")

  private val Insert: Command[(Int, String)] =
    sql"insert into schema_migrations (version, name) values ($int4, $text)".command
      .withQuerySummary("insert migration")
