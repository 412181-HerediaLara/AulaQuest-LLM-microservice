# Puente HTTP -> Kafka de la demo del evaluador (ver Bridge.java). Se compila contra los jars de
# apache/kafka (los mismos del broker local), así que no hace falta Maven ni dependencias nuevas.
# Las tres imágenes ya las usa el stack local (broker, Maven del CI).
FROM maven:3.9-eclipse-temurin-21 AS build
COPY --from=apache/kafka:3.8.0 /opt/kafka/libs /kafka-libs
COPY Bridge.java /src/Bridge.java
RUN javac --release 21 -cp "/kafka-libs/*" -d /out /src/Bridge.java

FROM apache/kafka:3.8.0
COPY --from=build /out /bridge
USER appuser
ENTRYPOINT ["java", "-Xmx160m", "-cp", "/bridge:/opt/kafka/libs/*", "Bridge"]
