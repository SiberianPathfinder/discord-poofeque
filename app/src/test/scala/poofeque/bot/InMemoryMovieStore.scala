package poofeque.bot

import cats.effect.IO
import cats.effect.kernel.Ref
import cats.syntax.eq.*

/**
 * Фейк [[MovieStore]] для тестов: фильмы в памяти, удалённые посты просто пропадают. Киновочинги
 * записываются в `recorded`, все они считаются розыгрышами по стратегии `authors`.
 */
final class InMemoryMovieStore private (
    val movies: Ref[IO, Map[String, MoviePost]],
    val recorded: Ref[IO, List[Cinemawatching]]
) extends MovieStore[IO]:

  def sync(posts: List[MoviePost]): IO[Int] =
    movies.modify { current =>
      val synced = posts.map(p => p.threadId -> p).toMap
      synced -> current.keySet.diff(synced.keySet).size
    }

  def tagged(tagId: String): IO[List[MoviePost]] =
    movies.get.map(_.values.filter(_.tagIds.exists(_ === tagId)).toList.sortBy(_.threadId))

  def unwatched(watchedTagId: String): IO[List[MoviePost]] =
    for
      posts <- movies.get
      drawn <- recorded.get.map(_.map(_.movie.threadId).toSet)
    yield posts.values.toList
      .filterNot(p => p.tagIds.exists(_ === watchedTagId) || drawn.contains(p.threadId))
      .sortBy(_.threadId)

  def record(cinemawatching: Cinemawatching): IO[Unit] =
    val threadId = cinemawatching.movie.threadId
    recorded.update(_ :+ cinemawatching) >>
      movies.update(
        _.updatedWith(threadId)(_.map(_.copy(tagIds = List(cinemawatching.replacementTagId))))
      )

  def authorPicks: IO[List[AuthorPick]] =
    recorded.get.map(_.map(c => AuthorPick(c.movie.authorId, c.remainingAuthors)))

object InMemoryMovieStore:

  def create(posts: List[MoviePost] = Nil): IO[InMemoryMovieStore] =
    for
      movies   <- Ref.of[IO, Map[String, MoviePost]](posts.map(p => p.threadId -> p).toMap)
      recorded <- Ref.of[IO, List[Cinemawatching]](Nil)
    yield new InMemoryMovieStore(movies, recorded)
