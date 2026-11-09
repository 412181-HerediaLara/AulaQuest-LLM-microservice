package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * #7611 · V98 con Postgres real y Flyway programático: la base arranca en V97 (sin el índice),
 * se siembran duplicados preexistentes y al aplicar V98 el DELETE de deduplicación conserva la
 * fila correcta —una publicada y, si no, la más antigua— y no toca lo que no es resultado de
 * material. No usa el contexto Spring: contenedor propio + JDBC.
 */
@DisplayName("Outbox · #7611 — Deduplicación de V98 sobre duplicados preexistentes")
class EventOutboxMaterialResultDedupMigrationIT {

  private static final String PRODUCER = "tema-07-llm-service";

  @Test
  void theDedupKeepsThePublishedRowElseTheOldest() throws Exception {
    try (PostgreSQLContainer<?> postgres =
        new PostgreSQLContainer<>(
            DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"))) {
      postgres.start();

      // Base en V97: event_outbox existe, sin el índice único parcial de V98.
      Flyway.configure()
        .placeholders(java.util.Map.of("existing_data_organization_id", "a0000000-0000-4000-8000-000000000001"))
          .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
          .schemas("llm")
          .defaultSchema("llm")
          .createSchemas(true)
          .target("97")
          .load()
          .migrate();

      String materialPublished = UUID.randomUUID().toString();
      String materialUnpublished = UUID.randomUUID().toString();
      String nonMaterialKey = UUID.randomUUID().toString();
      UUID publishedId = UUID.randomUUID();
      UUID oldestId = UUID.randomUUID();

      try (Connection connection = connect(postgres)) {
        // Grupo A: la publicada es la MÁS NUEVA; si la prioridad fuera por fecha, se perdería.
        seed(connection, UUID.randomUUID(), materialPublished, "MATERIAL_INDEXED", 1, false,
            "2025-01-01T00:00:00Z");
        seed(connection, publishedId, materialPublished, "MATERIAL_INDEXED", 1, true,
            "2026-01-01T00:00:00Z");
        seed(connection, UUID.randomUUID(), materialPublished, "MATERIAL_INDEXED", 1, false,
            "2025-06-01T00:00:00Z");

        // Grupo B: ninguna publicada; sobrevive la más antigua.
        seed(connection, oldestId, materialUnpublished, "MATERIAL_INDEXING_FAILED", 2, false,
            "2025-01-01T00:00:00Z");
        seed(connection, UUID.randomUUID(), materialUnpublished, "MATERIAL_INDEXING_FAILED", 2,
            false, "2025-06-01T00:00:00Z");

        // Grupo C: no es resultado de material; no se deduplica.
        seed(connection, UUID.randomUUID(), nonMaterialKey, "SCORE_CALCULATED", 1, false,
            "2025-01-01T00:00:00Z");
        seed(connection, UUID.randomUUID(), nonMaterialKey, "SCORE_CALCULATED", 1, false,
            "2025-06-01T00:00:00Z");
      }

      // Aplica V98 (sin target).
      Flyway.configure()
        .placeholders(java.util.Map.of("existing_data_organization_id", "a0000000-0000-4000-8000-000000000001"))
          .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
          .schemas("llm")
          .defaultSchema("llm")
          .load()
          .migrate();

      try (Connection connection = connect(postgres)) {
        assertThat(survivingId(connection, materialPublished, "MATERIAL_INDEXED", 1))
            .as("sobrevive la fila publicada")
            .isEqualTo(publishedId);
        assertThat(survivingId(connection, materialUnpublished, "MATERIAL_INDEXING_FAILED", 2))
            .as("sobrevive la fila más antigua")
            .isEqualTo(oldestId);
        assertThat(count(connection, nonMaterialKey, "SCORE_CALCULATED"))
            .as("lo que no es resultado de material no se deduplica")
            .isEqualTo(2);

        // El índice único parcial queda activo: un nuevo duplicado se rechaza.
        assertThatThrownBy(
                () ->
                    seed(connection, UUID.randomUUID(), materialPublished, "MATERIAL_INDEXED", 1,
                        false, "2026-02-01T00:00:00Z"))
            .isInstanceOf(SQLException.class);
      }
    }
  }

  private static Connection connect(PostgreSQLContainer<?> postgres) throws SQLException {
    return DriverManager.getConnection(
        postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
  }

  private static void seed(
      Connection connection,
      UUID eventId,
      String messageKey,
      String eventType,
      int version,
      boolean published,
      String createdAtIso)
      throws SQLException {
    String payload = "{\"material_id\":\"" + messageKey + "\",\"version\":" + version + "}";
    try (var statement =
        connection.prepareStatement(
            "insert into llm.event_outbox (event_id, topic, message_key, event_type, producer,"
                + " occurred_at, payload, published_at, created_at)"
                + " values (?, 'llm.events', ?, ?, '" + PRODUCER + "', now(), ?::jsonb, ?, ?)")) {
      statement.setObject(1, eventId);
      statement.setString(2, messageKey);
      statement.setString(3, eventType);
      statement.setString(4, payload);
      if (published) {
        statement.setObject(5, OffsetDateTime.parse(createdAtIso));
      } else {
        statement.setNull(5, Types.TIMESTAMP_WITH_TIMEZONE);
      }
      statement.setObject(6, OffsetDateTime.parse(createdAtIso));
      statement.executeUpdate();
    }
  }

  private static UUID survivingId(
      Connection connection, String messageKey, String eventType, int version) throws SQLException {
    try (var statement =
        connection.prepareStatement(
            "select event_id from llm.event_outbox where message_key = ? and event_type = ?"
                + " and (payload ->> 'version') = ?")) {
      statement.setString(1, messageKey);
      statement.setString(2, eventType);
      statement.setString(3, String.valueOf(version));
      try (var rows = statement.executeQuery()) {
        assertThat(rows.next()).as("queda una fila para %s", messageKey).isTrue();
        UUID id = rows.getObject(1, UUID.class);
        assertThat(rows.next()).as("queda exactamente una fila para %s", messageKey).isFalse();
        return id;
      }
    }
  }

  private static int count(Connection connection, String messageKey, String eventType)
      throws SQLException {
    try (var statement =
        connection.prepareStatement(
            "select count(*) from llm.event_outbox where message_key = ? and event_type = ?")) {
      statement.setString(1, messageKey);
      statement.setString(2, eventType);
      try (var rows = statement.executeQuery()) {
        rows.next();
        return rows.getInt(1);
      }
    }
  }
}
