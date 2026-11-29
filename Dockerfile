# syntax=docker/dockerfile:1.7

# Jar собирается снаружи образа: `sbt assembly` (в CI или локально).
# Образ только упаковывает готовый target/app.jar.
FROM gcr.io/distroless/java21-debian12:nonroot

COPY target/app.jar /opt/app/app.jar

EXPOSE 8080

ENTRYPOINT ["java", \
  "-XX:MaxRAMPercentage=75", \
  "-XX:+UseSerialGC", \
  "-XX:+ExitOnOutOfMemoryError", \
  "-jar", "/opt/app/app.jar"]
