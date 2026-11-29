package poofeque.discord.gateway

import cats.effect.{IO, Ref, Resource}
import fs2.Stream
import org.http4s.Uri

/**
 * Фейк транспорта Gateway. Каждое открытие соединения получает следующий сценарий входящих кадров.
 * Когда сценарии кончились, соединение закрывается фатальным кодом 4004, и клиент останавливается.
 */
final class FakeGateway private (
    scripts: Ref[IO, List[List[GatewayFrame]]],
    val sent: Ref[IO, List[String]],
    val opened: Ref[IO, List[Uri]]
):

  def open(uri: Uri): Resource[IO, GatewaySocket[IO]] =
    Resource.eval(next(uri)).map(script => socket(script))

  private def next(uri: Uri): IO[List[GatewayFrame]] =
    for
      _      <- opened.update(_ :+ uri)
      script <- scripts.modify {
        case head :: tail => (tail, head)
        case Nil          => (Nil, List(GatewayFrame.Closed(4004)))
      }
    yield script

  private def socket(script: List[GatewayFrame]): GatewaySocket[IO] =
    new GatewaySocket[IO]:
      def send(text: String): IO[Unit]     = sent.update(_ :+ text)
      def frames: Stream[IO, GatewayFrame] = Stream.emits(script)

object FakeGateway:

  def create(scripts: List[List[GatewayFrame]]): IO[FakeGateway] =
    for
      queue  <- Ref.of[IO, List[List[GatewayFrame]]](scripts)
      sent   <- Ref.of[IO, List[String]](Nil)
      opened <- Ref.of[IO, List[Uri]](Nil)
    yield new FakeGateway(queue, sent, opened)
