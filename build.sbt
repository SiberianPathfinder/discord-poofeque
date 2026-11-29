import org.typelevel.sbt.tpolecat.DevMode
import org.typelevel.scalacoptions.ScalacOptions

ThisBuild / organization := "io.github.poofeque"
ThisBuild / scalaVersion := "3.3.8"

// scalac-флаги отдаём sbt-tpolecat. Локально — DevMode (warnings не фатальны),
// в CI — CiMode (-Werror), если задана переменная окружения SBT_TPOLECAT_CI=1.
ThisBuild / tpolecatDefaultOptionsMode := DevMode

val V = new {
  val catsEffect = "3.7.1"
  val circe      = "0.14.16"
  val fs2        = "3.14.0"
  val scodec     = "1.2.5"
  val http4s     = "0.23.38"
  val log4cats   = "2.8.0"
  val logback    = "1.5.38"
  val munitCE    = "2.2.1"
  val sttp       = "4.0.27"
  val tapir      = "1.13.33"
}

lazy val root = project
  .in(file("."))
  .settings(
    name := "discord-poofeque",
    // Сервис, а не библиотека: артефакты не публикуем
    publish / skip := true,
    libraryDependencies ++= Seq(
      "org.typelevel"                 %% "cats-effect"         % V.catsEffect,
      "org.http4s"                    %% "http4s-ember-server" % V.http4s,
      "org.http4s"                    %% "http4s-dsl"          % V.http4s,
      "org.http4s"                    %% "http4s-ember-client" % V.http4s,
      "org.http4s"                    %% "http4s-circe"        % V.http4s,
      "org.typelevel"                 %% "log4cats-slf4j"      % V.log4cats,
      "com.softwaremill.sttp.tapir"   %% "tapir-core"          % V.tapir,
      "com.softwaremill.sttp.tapir"   %% "tapir-json-circe"    % V.tapir,
      "com.softwaremill.sttp.tapir"   %% "tapir-sttp-client4"  % V.tapir,
      "com.softwaremill.sttp.client4" %% "http4s-backend"      % V.sttp,
      "io.circe"                      %% "circe-generic"       % V.circe,
      "io.circe"                      %% "circe-parser"        % V.circe,
      "co.fs2"                        %% "fs2-io"              % V.fs2,
      "org.scodec"                    %% "scodec-bits"         % V.scodec,
      "ch.qos.logback"                 % "logback-classic"     % V.logback % Runtime,
      "org.typelevel"                 %% "munit-cats-effect"   % V.munitCE % Test
    ),
    tpolecatScalacOptions += ScalacOptions.release("17"),
    javacOptions ++= Seq("--release", "17"),
    Compile / run / fork             := true,
    assembly / mainClass             := Some("poofeque.Main"),
    assembly / assemblyOutputPath    := target.value / "app.jar",
    assembly / assemblyMergeStrategy := {
      case PathList("META-INF", "versions", _, "module-info.class") => MergeStrategy.discard
      case "module-info.class"                                      => MergeStrategy.discard
      case x                                                        =>
        val previous = (assembly / assemblyMergeStrategy).value
        previous(x)
    }
  )
