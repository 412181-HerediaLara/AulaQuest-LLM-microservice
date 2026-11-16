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

/** M5 (V264, parte de deferred_evaluations) sobre una base V262 con evaluaciones diferidas de cada estado: se
 * conservan todas con sus valores, ai_hold_until queda vacío y solo cabe mientras la fila espera o corre, y las
 * tres causas de retención se aceptan. */
class FlywayV264DeferredEvaluationPolicyHoldTest {
  private static final UUID DEFAULT_ORG = UUID.fromString("a0000000-0000-4000-8000-000000000001");
  private static final String TABLE = "llm.deferred_evaluations";

  @Test
  void keepsExistingRowsAndAdmitsTheHoldCausesWithADeadlineOnlyWhileTheRowIsOpen() {
    try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(
        DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"))) {
      postgres.start();
      flyway(postgres, "262").migrate();
      JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
          postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
      insert(jdbc, "DEFERRED", "EVALUATOR_UNAVAILABLE");
      insert(jdbc, "RETRY_EXHAUSTED", "EVALUATOR_UNAVAILABLE");
      insert(jdbc, "COMPLETED", null);
      assertRejected("causa nueva antes de V264", () -> insert(jdbc, "DEFERRED", "FUNCTION_OFF"));

      flyway(postgres, null).migrate();

      assertThat(jdbc.queryForObject("select count(*) from " + TABLE, Integer.class)).isEqualTo(3);
      assertThat(jdbc.queryForList("select state || '/' || coalesce(deferral_cause, '-') from " + TABLE
          + " order by state", String.class)).containsExactly("COMPLETED/-", "DEFERRED/EVALUATOR_UNAVAILABLE",
          "RETRY_EXHAUSTED/EVALUATOR_UNAVAILABLE");
      assertThat(jdbc.queryForObject("select count(*) from " + TABLE + " where ai_hold_until is not null",
          Integer.class)).as("las filas existentes no quedan retenidas").isZero();

      for (String cause : List.of("TEACHER_KEY_UNAVAILABLE", "FUNCTION_OFF", "FUNCTION_REQUIRES_TEACHER_KEY")) {
        UUID held = insert(jdbc, "DEFERRED", cause);
        jdbc.update("update " + TABLE + " set ai_hold_until = now() + interval '72 hours' where attempt_id = ?", held);
      }
      assertThat(jdbc.queryForObject("select count(*) from " + TABLE + " where ai_hold_until is not null",
          Integer.class)).isEqualTo(3);
      UUID running = insert(jdbc, "DEFERRED", "FUNCTION_OFF");
      jdbc.update("update " + TABLE + " set state = 'RUNNING', ai_hold_until = now() where attempt_id = ?", running);
      assertRejected("retención en una fila agotada", () -> jdbc.update("update " + TABLE
          + " set ai_hold_until = now() where state = 'RETRY_EXHAUSTED'"));
      assertRejected("retención en una fila completada", () -> jdbc.update("update " + TABLE
          + " set ai_hold_until = now() where state = 'COMPLETED'"));
      assertRejected("causa desconocida", () -> insert(jdbc, "DEFERRED", "OTRA"));
      assertThat(jdbc.queryForObject("select count(*) from pg_indexes where schemaname = 'llm'"
          + " and indexname = 'deferred_evaluations_ai_hold_idx'", Integer.class)).isEqualTo(1);
    }
  }

  private static UUID insert(JdbcTemplate jdbc, String state, String cause) {
    UUID id = UUID.randomUUID();
    boolean closed = "RETRY_EXHAUSTED".equals(state) || "COMPLETED".equals(state);
    jdbc.update("insert into " + TABLE + " (attempt_id, course_cohort_id, learner_id, transcript, retry_count,"
        + " max_retries, state, last_reason, deferral_cause, organization_id) values (?, ?, ?, ?::jsonb, 0, 5, ?,"
        + " 'MODEL_UNAVAILABLE', ?, ?)",
        id, UUID.randomUUID(), UUID.randomUUID(), closed ? null : "[]", state, cause, DEFAULT_ORG);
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
