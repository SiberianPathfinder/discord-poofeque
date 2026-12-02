import org.typelevel.sbt.tpolecat.DevMode
import org.typelevel.scalacoptions.ScalacOptions

ThisBuild / organization := "io.github.poofeque"
ThisBuild / scalaVersion := "3.3.9"

// scalac-флаги отдаём sbt-tpolecat. Локально — DevMode (warnings не фатальны),
// в CI — CiMode (-Werror), если задана переменная окружения SBT_TPOLECAT_CI=1.
ThisBuild / tpolecatDefaultOptionsMode := DevMode

val V = new {
  val catsEffect = "3.7.1"
  val connectRpc = "1.0-M07"
  val circe      = "0.14.16"
  val fs2        = "3.14.0"
  val scodec     = "1.2.5"
  val http4s     = "0.23.38"
  val log4cats   = "2.8.0"
  val logback    = "1.5.38"
  val slf4j      = "2.0.17"       // та же версия, что тянет logback
  val munitCE    = "2.2.1"
  val otel       = "1.68.0"
  val otelInstr  = "2.34.0-alpha" // собран против otel 1.68.0
  val otel4s     = "1.2.0"        // тоже на otel 1.68.0
  // RC: стабильный 1.0.0 собран на otel4s 0.16 и несовместим с нашим otel4s 1.x
  val skunk          = "2.0.0-RC3"
  val sttp           = "4.0.27"
  val tapir          = "1.13.33"
  val testcontainers = "2.0.5"
}

// Байткод и API — под рантайм образа (distroless/java21), даже если локальный JDK новее.
val javaRelease = "21"

lazy val commonSettings = Seq(
  // Сервис, а не библиотека: артефакты не публикуем
  publish / skip := true,
  tpolecatScalacOptions += ScalacOptions.release(javaRelease),
  javacOptions ++= Seq("--release", javaRelease),
  libraryDependencies += "org.typelevel" %% "munit-cats-effect" % V.munitCE % Test
)

lazy val root = project
  .in(file("."))
  .aggregate(discordClient, api, app, integration)
  .settings(
    name           := "discord-poofeque",
    publish / skip := true,
    // `sbt assembly` в корне собирает только бота: так его вызывает Deploy в приватном репо.
    assembly / aggregate := false,
    assembly             := (app / assembly).value,
    // `sbt test` в корне — тесты без Docker. Интеграционные: `sbt integration/test`.
    // Остальные задачи (форматирование, компиляция) по-прежнему идут по всем модулям.
    Test / test / aggregate := false,
    Test / test             := {
      (discordClient / Test / test).value
      (api / Test / test).value
      (app / Test / test).value
    }
  )

/** Клиент Discord: Gateway (WebSocket) и REST. О боте ничего не знает. */
lazy val discordClient = project
  .in(file("discord-client"))
  .settings(commonSettings)
  .settings(
    name := "discord-client",
    libraryDependencies ++= Seq(
      "org.typelevel"                 %% "cats-effect"         % V.catsEffect,
      "co.fs2"                        %% "fs2-io"              % V.fs2,
      "org.scodec"                    %% "scodec-bits"         % V.scodec,
      "org.http4s"                    %% "http4s-ember-client" % V.http4s,
      "org.typelevel"                 %% "log4cats-slf4j"      % V.log4cats,
      "com.softwaremill.sttp.tapir"   %% "tapir-core"          % V.tapir,
      "com.softwaremill.sttp.tapir"   %% "tapir-json-circe"    % V.tapir,
      "com.softwaremill.sttp.tapir"   %% "tapir-sttp-client4"  % V.tapir,
      "com.softwaremill.sttp.client4" %% "http4s-backend"      % V.sttp,
      "io.circe"                      %% "circe-generic"       % V.circe,
      "io.circe"                      %% "circe-parser"        % V.circe,
      // Только API метрик: SDK и экспорт настраивает приложение
      "org.typelevel" %% "otel4s-core-metrics"             % V.otel4s,
      "org.typelevel" %% "otel4s-oteljava-metrics-testkit" % V.otel4s % Test,
      // Logback живёт в app, а тестам клиента нужен хоть какой-то провайдер SLF4J,
      // иначе SLF4J ругается на его отсутствие
      "org.slf4j" % "slf4j-nop" % V.slf4j % Test
    )
  )

/**
 * Контракт API бота: `.proto` и сгенерированный по ним код (сообщения ScalaPB и сервисы Connect).
 */
lazy val api = project
  .in(file("api"))
  .enablePlugins(ConnectRpcScalaPlugin)
  .settings(commonSettings)
  .settings(
    name                   := "api",
    connectRpcScalaVersion := V.connectRpc,
    // Сгенерированный код не правим, поэтому и его предупреждения не нужны
    scalacOptions += "-Wconf:src=src_managed/.*:s"
  )

/** Бот: команды, HTTP, точка входа. */
lazy val app = project
  .in(file("app"))
  .dependsOn(discordClient, api)
  .settings(commonSettings)
  .settings(
    name := "app",
    libraryDependencies ++= Seq(
      "org.http4s" %% "http4s-ember-server"      % V.http4s,
      "org.http4s" %% "http4s-dsl"               % V.http4s,
      "org.http4s" %% "http4s-circe"             % V.http4s,
      "me.ivovk"   %% "connect-rpc-scala-http4s" % V.connectRpc,
      // В Compile, а не Runtime: AdminService меняет уровни логгеров через API logback
      "ch.qos.logback" % "logback-classic" % V.logback,
      // OpenTelemetry SDK, настраивается переменными OTEL_*. Appender отдаёт ему события logback.
      "io.opentelemetry" % "opentelemetry-sdk-extension-autoconfigure" % V.otel,
      "io.opentelemetry.instrumentation" % "opentelemetry-logback-appender-1.0" % V.otelInstr,
      ("io.opentelemetry"                % "opentelemetry-exporter-otlp"        % V.otel)
        .exclude("io.opentelemetry", "opentelemetry-exporter-sender-okhttp"),
      // OTLP через HttpClient из JDK, а не OkHttp: в jar не попадают OkHttp и Kotlin
      "io.opentelemetry" % "opentelemetry-exporter-sender-jdk" % V.otel,
      // Метрики: otel4s поверх того же SDK, метрики JVM и рантайма cats-effect
      "org.typelevel"                   %% "otel4s-oteljava"                 % V.otel4s,
      "org.typelevel"                   %% "otel4s-instrumentation-metrics"  % V.otel4s,
      "io.opentelemetry.instrumentation" % "opentelemetry-runtime-telemetry" % V.otelInstr,
      // Postgres: свой протокол на fs2, без JDBC. Пишет метрику db.client.operation.duration
      "org.tpolecat"  %% "skunk-core"                      % V.skunk,
      "org.typelevel" %% "otel4s-oteljava-metrics-testkit" % V.otel4s % Test
    ),
    Compile / run / fork := true,
    assembly / mainClass := Some("poofeque.Main"),
    // Корневой target/app.jar ждут Dockerfile и Deploy
    assembly / assemblyOutputPath    := (ThisBuild / baseDirectory).value / "target" / "app.jar",
    assembly / assemblyMergeStrategy := {
      case PathList("META-INF", "versions", _, "module-info.class") => MergeStrategy.discard
      case "module-info.class"                                      => MergeStrategy.discard
      case x                                                        =>
        val previous = (assembly / assemblyMergeStrategy).value
        previous(x)
    }
  )

/** Интеграционные тесты бота, которым нужен Docker: SQL на настоящем Postgres из Testcontainers. */
lazy val integration = project
  .in(file("integration"))
  .dependsOn(app)
  .settings(commonSettings)
  .settings(
    name := "integration",
    libraryDependencies ++= Seq(
      "org.testcontainers" % "testcontainers"                  % V.testcontainers % Test,
      "org.typelevel"     %% "otel4s-oteljava-metrics-testkit" % V.otel4s         % Test
    )
  )
