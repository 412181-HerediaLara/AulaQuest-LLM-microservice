package ar.edu.utn.frc.tup.piv.llm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** M5 (V262, parte de inference_operations) sobre una base V261 con operaciones de inferencia de cada estado: se
 * conservan todas con sus valores, ai_hold_until queda vacío y solo cabe en WAITING, y los motivos nuevos se aceptan. */
class FlywayV262PracticalInferencePolicyHoldTest {
  private static final UUID DEFAULT_ORG = UUID.fromString("a0000000-0000-4000-8000-000000000001");
  private static final String TABLE = "llm.inference_operations";

  @Test
  void keepsExistingOperationsAndAdmitsTheHoldReasonsOnlyWhileWaiting() {
    try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(
        DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"))) {
      postgres.start();
      flyway(postgres, "261").migrate();
      JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
          postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
      insert(jdbc, "WAITING", "BUDGET_EXHAUSTED", null);
      insert(jdbc, "FAILED", null, "PROVIDER_ERROR");
      UUID accepted = insert(jdbc, "ACCEPTED", null, null);
      assertRejected("motivo de espera nuevo antes de V262",
          () -> insert(jdbc, "WAITING", "FUNCTION_OFF", null));
      assertRejected("motivo de fallo nuevo antes de V262",
          () -> insert(jdbc, "FAILED", null, "AI_UNAVAILABLE_MANUAL"));

      flyway(postgres, null).migrate();

      assertThat(jdbc.queryForObject("select count(*) from " + TABLE, Integer.class)).isEqualTo(3);
      assertThat(jdbc.queryForList("select status || '/' || coalesce(waiting_reason, '-') || '/'"
          + " || coalesce(failure_reason, '-') from " + TABLE + " order by status", String.class)).containsExactlyInAnyOrder(
          "WAITING/BUDGET_EXHAUSTED/-", "FAILED/-/PROVIDER_ERROR", "ACCEPTED/-/-");
      assertThat(jdbc.queryForObject("select count(*) from " + TABLE + " where ai_hold_until is not null",
          Integer.class)).as("las operaciones existentes no quedan retenidas").isZero();

      for (String reason : List.of("TEACHER_KEY_UNAVAILABLE", "FUNCTION_OFF", "FUNCTION_REQUIRES_TEACHER_KEY")) {
        UUID held = insert(jdbc, "WAITING", reason, null);
        jdbc.update("update " + TABLE + " set ai_hold_until = now() + interval '72 hours' where inference_id = ?",
            held);
      }
      assertThat(jdbc.queryForObject("select count(*) from " + TABLE + " where ai_hold_until is not null",
          Integer.class)).isEqualTo(3);
      UUID expired = insert(jdbc, "WAITING", "FUNCTION_OFF", null);
      jdbc.update("update " + TABLE + " set status = 'FAILED', failure_reason = 'AI_UNAVAILABLE_MANUAL',"
          + " request_payload = null, completed_at = now() where inference_id = ?", expired);
      assertThat(jdbc.queryForObject("select failure_reason from " + TABLE + " where inference_id = ?",
          String.class, expired)).isEqualTo("AI_UNAVAILABLE_MANUAL");
      assertRejected("retención fuera de WAITING", () -> jdbc.update("update " + TABLE
          + " set ai_hold_until = now() where inference_id = ?", accepted));
      assertRejected("motivo de espera desconocido", () -> insert(jdbc, "WAITING", "OTRO", null));
      assertThat(jdbc.queryForObject("select count(*) from pg_indexes where schemaname = 'llm'"
          + " and indexname = 'inference_operations_ai_hold_idx'", Integer.class)).isEqualTo(1);
    }
  }

  private static UUID insert(JdbcTemplate jdbc, String status, String waitingReason, String failureReason) {
    UUID id = UUID.randomUUID();
    boolean terminal = "FAILED".equals(status);
    jdbc.update("insert into " + TABLE + " (caller_service, course_cohort_id, inference_id, request_sha256, purpose,"
        + " status, waiting_reason, failure_reason, request_payload, estimated_usd, completed_at,"
        + " idempotency_expires_at, organization_id) values ('practical-challenge-service', ?, ?, ?,"
        + " 'PRACTICAL_GRADER', ?, ?, ?, ?::jsonb, 0.01, ?, now() + interval '1 year', ?)",
        UUID.randomUUID(), id, "a".repeat(64), status, waitingReason, failureReason,
        terminal ? null : "{}", terminal ? java.sql.Timestamp.from(java.time.Instant.now()) : null, DEFAULT_ORG);
    return id;
  }

  private static void assertRejected(String why, Runnable action) {
    assertThatThrownBy(action::run).as(why).isInstanceOf(DataAccessException.class);
  }

  private static Flyway flyway(PostgreSQLContainer<?> postgres, String target) {
    var configuration = Flyway.configure()
        .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
        .schemas("llm").defaultSchema("llm").createSchemas(true)
        .placeholders(Map.of("existing_data_organization_id", DEFAULT_ORG.toString()));
    if (target != null) {
      configuration.target(target);
    }
    return configuration.load();
  }
}
