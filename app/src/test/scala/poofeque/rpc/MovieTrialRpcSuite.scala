package poofeque.rpc

import cats.effect.IO
import cats.effect.std.Random
import connectrpc.Code
import me.ivovk.connect_rpc_scala.ConnectException
import munit.CatsEffectSuite
import poofeque.bot.{InMemoryMovieStore, MovieFixture, MoviePost}
import poofeque.v1.movie.Movie
import poofeque.v1.movie_trial.{LoadRequest, PickRequest, VoidRequest}

class MovieTrialRpcSuite extends CatsEffectSuite:

  private val tag = MovieFixture.tag

  /** Brazil без реакций: выбор детерминирован, первым всегда Alien. */
  private val posts = MoviePost("3", "Brazil", "703", "user703", List(tag), 0) :: MovieFixture.posts

  private val alien  = Movie("1", "Alien", 3, 1.0, "701", "user701")
  private val brazil = Movie("3", "Brazil", 0, 0.0, "703", "user703")

  private def trial[A](run: (InMemoryMovieStore, MovieTrialRpc[IO]) => IO[A]): IO[A] =
    for
      store  <- InMemoryMovieStore.create(posts)
      random <- Random.scalaUtilRandom[IO]
      rpc    <- MovieTrialRpc.create(store, random)
      result <- run(store, rpc)
    yield result

  test("load returns the films under the tag with chances") {
    trial { (_, rpc) =>
      for resp <- rpc.load(LoadRequest(tag))
      yield assertEquals(resp.movies, List(alien, brazil))
    }
  }

  test("pick takes the chosen film out of the pool and records nothing") {
    trial { (store, rpc) =>
      for
        _        <- rpc.load(LoadRequest(tag))
        first    <- rpc.pick(PickRequest())
        second   <- rpc.pick(PickRequest())
        recorded <- store.recorded.get
      yield
        assertEquals(first.movie, Some(alien))
        assertEquals(first.candidates, List(alien, brazil))
        assertEquals(second.movie, None)
        assertEquals(second.candidates, List(brazil))
        assertEquals(recorded, Nil)
    }
  }

  test("load replaces the pool") {
    trial { (_, rpc) =>
      for
        _    <- rpc.load(LoadRequest(tag))
        _    <- rpc.pick(PickRequest())
        _    <- rpc.load(LoadRequest(tag))
        resp <- rpc.pick(PickRequest())
      yield assertEquals(resp.movie, Some(alien))
    }
  }

  test("void empties the pool") {
    trial { (_, rpc) =>
      for
        _    <- rpc.load(LoadRequest(tag))
        _    <- rpc.void(VoidRequest())
        resp <- rpc.pick(PickRequest())
      yield
        assertEquals(resp.movie, None)
        assertEquals(resp.candidates, Nil)
    }
  }

  test("load without a tag is invalid_argument") {
    trial { (_, rpc) =>
      for result <- rpc.load(LoadRequest(" ")).attempt
      yield assertEquals(result, Left(ConnectException(Code.InvalidArgument, "tag_id is required")))
    }
  }
