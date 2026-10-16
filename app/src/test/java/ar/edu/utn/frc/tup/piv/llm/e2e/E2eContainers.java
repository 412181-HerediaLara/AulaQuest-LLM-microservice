package ar.edu.utn.frc.tup.piv.llm.e2e;

import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.containers.KafkaContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Postgres (pgvector) y Kafka compartidos por los E2E sobre HTTP real, vía
 * {@code @ImportTestcontainers(E2eContainers.class)}. Antes cada clase levantaba su propio par de
 * contenedores (~10 s por clase solo en Kafka); ahora arrancan una vez por JVM y Ryuk los baja al
 * terminar. Al ser la misma fuente de conexión, las clases con igual configuración comparten
 * además el contexto de Spring. Los tests no asumen una base vacía: cada uno usa ids propios.
 *
 * <p>Compartir contexto también comparte su estado en memoria, como el {@code MeterRegistry}: un
 * contador que otra clase ya incrementó no arranca en 0. Un E2E nuevo que afirme valores exactos de
 * métricas debe usar etiquetas propias (p. ej. una cohorte aleatoria), comparar contra el valor
 * previo o limitarse a gauges que el propio test fija justo antes del scrape. Tampoco debe dejar
 * trabajos encolados que un worker de otro contexto pueda tomar de la base compartida.
 */
final class E2eContainers {

  @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>(
          DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"));

  @ServiceConnection
  static final KafkaContainer KAFKA =
      new KafkaContainer(DockerImageName.parse("confluentinc/cp-kafka:7.6.1"));

  private E2eContainers() {}
}
