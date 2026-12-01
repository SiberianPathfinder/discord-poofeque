package poofeque.discord.gateway

import cats.effect.std.{Queue, Random, Supervisor}
import cats.effect.syntax.spawn.genSpawnOps
import cats.effect.{Deferred, Ref, Resource, Temporal}
import cats.syntax.applicativeError.*
import cats.syntax.flatMap.*
import cats.syntax.functor.*
import fs2.Stream
import io.circe.Json
import io.circe.parser.decode
import java.util.concurrent.TimeUnit
import org.http4s.Uri
import org.typelevel.log4cats.{Logger, LoggerFactory}
import org.typelevel.otel4s.metrics.Meter
import poofeque.discord.Inbound
import scala.concurrent.duration.FiniteDuration
import scala.util.matching.Regex

/** Что делать после закрытия соединения. */
private enum Outcome:
  /** Переподключиться и возобновить сессию. */
  case Resume

  /** Переподключиться и пройти Identify заново. */
  case Reidentify

  /** Ошибка, которую переподключение не исправит: неверный токен или intents. */
  case Fatal(code: Int)

/**
 * Соединение на время одной попытки: транспорт, supervisor для heartbeat и итог. `pending` — момент
 * отправки неподтверждённого heartbeat по монотонным часам, `None`, если ACK уже пришёл.
 */
final private case class Connection[F[_]](
    socket: GatewaySocket[F],
    supervisor: Supervisor[F],
    end: Deferred[F, Outcome],
    pending: Ref[F, Option[FiniteDuration]]
)

/**
 * Клиент Gateway: держит соединение, отвечает на heartbeat, переподключается и возобновляет сессию.
 * Вызовы slash-команд и запросы подсказок приходят через [[interactions]].
 */
final class DiscordGatewayClient[F[_]: Temporal] private (
    open: Uri => Resource[F, GatewaySocket[F]],
    token: String,
    reconnectDelay: F[Unit],
    state: Ref[F, SessionState],
    queue: Queue[F, Option[Inbound]],
    random: Random[F],
    metrics: GatewayMetrics[F]
)(using logger: Logger[F]):

  /**
   * Поток вызовов slash-команд и запросов подсказок. Соединение открывается при подписке и
   * закрывается при её отмене. Поток завершается, если Discord закрыл соединение фатальным кодом.
   */
  def interactions: Stream[F, Inbound] =
    Stream
      .resource(run.background.map(_ => ()))
      .flatMap(_ => Stream.fromQueueNoneTerminated(queue))

  /** Цикл переподключения. Завершается только при фатальном коде. */
  private def run: F[Unit] =
    state.get
      .flatMap(s => connectOnce(gatewayUri(s)))
      .flatTap(metrics.disconnected)
      .handleErrorWith(e =>
        logger.error(e)("Gateway connection failed") >> metrics.failed.as[Outcome](Outcome.Resume)
      )
      .flatMap {
        case Outcome.Resume      => reconnectDelay >> run
        case Outcome.Reidentify  => state.set(SessionState.empty) >> reconnectDelay >> run
        case Outcome.Fatal(code) =>
          logger.error(s"Gateway closed with fatal code $code, stopping") >> queue.offer(None)
      }

  /** Одна попытка: читаем кадры, пока соединение не закроется или не придёт итог. */
  private def connectOnce(uri: Uri): F[Outcome] =
    open(uri).use { socket =>
      Deferred[F, Outcome].flatMap { end =>
        Ref.of[F, Option[FiniteDuration]](None).flatMap { pending =>
          Supervisor[F].use { supervisor =>
            val conn = Connection(logged(socket), supervisor, end, pending)
            readFrames(conn).background.use(_ => end.get)
          }
        }
      }
    }

  /** Читает кадры до закрытия. Ошибка чтения тоже ведёт к переподключению. */
  private def readFrames(conn: Connection[F]): F[Unit] =
    conn.socket.frames
      .evalMap(frame => handle(conn)(frame))
      .compile
      .drain
      .attempt
      .flatMap {
        case Left(e)  => logger.error(e)("Gateway read failed")
        case Right(_) => logger.info("Gateway closed the connection")
      } >> conn.end.complete(Outcome.Resume).void

  /** Исходящие кадры в лог. Токен в логе заменяется маской. */
  private def logged(socket: GatewaySocket[F]): GatewaySocket[F] =
    new GatewaySocket[F]:
      def send(text: String): F[Unit] =
        logger.info(s"-> ${DiscordGatewayClient.redact(text)}") >> socket.send(text)
      def frames: Stream[F, GatewayFrame] = socket.frames

  private def handle(conn: Connection[F])(frame: GatewayFrame): F[Unit] =
    frame match
      case GatewayFrame.Closed(code) =>
        logger.info(s"<- close $code") >> conn.end.complete(closeOutcome(code)).void
      case GatewayFrame.Text(text) =>
        decode[GatewayPayload](text) match
          case Left(error)    => logger.warn(s"Unreadable gateway frame: ${error.getMessage}")
          case Right(payload) =>
            logger.info(
              s"<- ${GatewayOp.name(payload.op)}: ${DiscordGatewayClient.redact(text)}"
            ) >> dispatch(conn)(payload)

  private def dispatch(conn: Connection[F])(payload: GatewayPayload): F[Unit] =
    payload.op match
      case GatewayOp.Hello     => onHello(conn, payload)
      case GatewayOp.Dispatch  => onDispatch(payload)
      case GatewayOp.Heartbeat =>
        state.get.flatMap(s => conn.socket.send(GatewayFrames.heartbeat(s.seq)))
      case GatewayOp.HeartbeatAck   => onHeartbeatAck(conn)
      case GatewayOp.Reconnect      => conn.end.complete(Outcome.Resume).void
      case GatewayOp.InvalidSession =>
        val resumable = payload.d.flatMap(_.asBoolean).getOrElse(false)
        conn.end.complete(if resumable then Outcome.Resume else Outcome.Reidentify).void
      case other => logger.debug(s"Ignoring gateway op ${GatewayOp.name(other)}")

  /** Hello задаёт интервал heartbeat. После него сразу идёт Identify или Resume. */
  private def onHello(conn: Connection[F], payload: GatewayPayload): F[Unit] =
    payload.d.flatMap(_.hcursor.get[Long]("heartbeat_interval").toOption) match
      case None =>
        logger.warn("Hello without heartbeat interval") >> conn.end.complete(Outcome.Resume).void
      case Some(intervalMs) =>
        conn.supervisor.supervise(heartbeat(conn, intervalMs)).void >> authenticate(conn.socket)

  private def authenticate(socket: GatewaySocket[F]): F[Unit] =
    state.get.flatMap { s =>
      s.sessionId match
        case Some(id) => socket.send(GatewayFrames.resume(token, id, s.seq))
        case None     => socket.send(GatewayFrames.identify(token, GatewayIntents.Guilds))
    }

  /**
   * Первый heartbeat со случайной задержкой до интервала, дальше каждые `intervalMs`. Если прошлый
   * heartbeat не подтверждён, соединение считается зависшим и переподключается.
   */
  private def heartbeat(conn: Connection[F], intervalMs: Long): F[Unit] =
    val period = FiniteDuration(intervalMs, TimeUnit.MILLISECONDS)

    def beat: F[Unit] =
      Temporal[F].monotonic.flatMap(now => conn.pending.getAndSet(Some(now))).flatMap {
        case None =>
          state.get.flatMap(s => conn.socket.send(GatewayFrames.heartbeat(s.seq))) >>
            Temporal[F].sleep(period) >> beat
        case Some(_) =>
          logger.warn("Heartbeat was not acknowledged, reconnecting") >>
            conn.end.complete(Outcome.Resume).void
      }

    random.nextDouble.flatMap(j => Temporal[F].sleep(period * j)) >> beat

  /** ACK закрывает ожидание. Время от heartbeat до ACK — задержка до Discord. */
  private def onHeartbeatAck(conn: Connection[F]): F[Unit] =
    Temporal[F].monotonic.flatMap { now =>
      conn.pending.getAndSet(None).flatMap {
        case Some(sent) => metrics.heartbeatAcknowledged(now - sent)
        case None       => Temporal[F].unit
      }
    }

  private def onDispatch(payload: GatewayPayload): F[Unit] =
    state.update(s => payload.s.fold(s)(seq => s.copy(seq = Some(seq)))) >>
      onEvent(payload.t, payload.d)

  private def onEvent(eventName: Option[String], d: Option[Json]): F[Unit] =
    (eventName, d) match
      case (Some("READY"), Some(data))              => onReady(data)
      case (Some("RESUMED"), _)                     => logger.info("Gateway session resumed")
      case (Some("INTERACTION_CREATE"), Some(data)) => onInteraction(data)
      case _                                        => Temporal[F].unit

  private def onReady(d: Json): F[Unit] =
    GatewayEvents.ready(d) match
      case Left(error)                   => logger.warn(s"Bad READY payload: ${error.message}")
      case Right((sessionId, resumeUrl)) =>
        // Битый resume_gateway_url не фатален: переподключаемся по адресу по умолчанию.
        state.update(
          _.copy(sessionId = Some(sessionId), resumeUrl = Uri.fromString(resumeUrl).toOption)
        ) >>
          logger.info("Gateway ready")

  private def onInteraction(d: Json): F[Unit] =
    GatewayEvents.interaction(d) match
      case Left(error)    => logger.warn(s"Bad INTERACTION_CREATE payload: ${error.message}")
      case Right(Some(i)) => queue.offer(Some(i))
      case Right(None)    => Temporal[F].unit

  private def gatewayUri(s: SessionState): Uri =
    s.resumeUrl
      .getOrElse(DiscordGatewayClient.DefaultUri)
      .withPath(Uri.Path.Root)
      .withQueryParam("v", "10")
      .withQueryParam("encoding", "json")

private def closeOutcome(code: Int): Outcome = code match
  case 4004 | 4010 | 4011 | 4012 | 4013 | 4014 => Outcome.Fatal(code)
  case 4007 | 4009                             => Outcome.Reidentify
  case _                                       => Outcome.Resume

object DiscordGatewayClient:

  val DefaultUri: Uri = Uri(
    scheme = Some(Uri.Scheme.unsafeFromString("wss")),
    authority = Some(Uri.Authority(host = Uri.RegName("gateway.discord.gg")))
  )

  /**
   * Создаёт клиент. `open` открывает транспорт (настоящий или фейк), `reconnectDelay` задаёт паузу
   * перед переподключением.
   */
  def create[F[_]: Temporal](
      open: Uri => Resource[F, GatewaySocket[F]],
      token: String,
      reconnectDelay: F[Unit],
      random: Random[F]
  )(using loggers: LoggerFactory[F], meter: Meter[F]): F[DiscordGatewayClient[F]] =
    for
      logger  <- loggers.create
      state   <- Ref.of[F, SessionState](SessionState.empty)
      queue   <- Queue.unbounded[F, Option[Inbound]]
      metrics <- GatewayMetrics.create[F]
    yield new DiscordGatewayClient[F](open, token, reconnectDelay, state, queue, random, metrics)(
      using
      Temporal[F],
      logger
    )

  private val TokenField: Regex = "\"token\"\\s*:\\s*\"[^\"]*\"".r

  /**
   * Маскирует поля `token` в кадре для лога: токен бота в Identify и Resume, токен interaction в
   * INTERACTION_CREATE (15 минут по нему можно отвечать от имени бота).
   */
  private[gateway] def redact(text: String): String =
    TokenField.replaceAllIn(text, "\"token\":\"<redacted>\"")
