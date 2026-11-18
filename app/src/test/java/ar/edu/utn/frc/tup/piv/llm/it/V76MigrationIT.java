package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** Verifica V110 de forma incremental: owner_user_id nullable y compatibilidad de datos. */
@EnabledIfSystemProperty(named = "integration", matches = "true")
class V76MigrationIT {

  @Test
  void dropsNotNullOnOwnerUserIdIncrementallyAndIdempotently() {
    try (PostgreSQLContainer<?> postgres = newContainer()) {
      postgres.start();
      flyway(postgres, "109").migrate();
      JdbcTemplate jdbc = jdbc(postgres);

      // En V75, verificar que owner_user_id era NOT NULL
      assertThat(jdbc.queryForObject(
          "select is_nullable from information_schema.columns "
              + "where table_schema='llm' and table_name='gateway_budget_reservations' "
              + "and column_name='owner_user_id'", String.class)).isEqualTo("NO");

      UUID legacyOwner = UUID.randomUUID();
      UUID legacyCohort = UUID.randomUUID();
      UUID legacyReservation = UUID.randomUUID();
      jdbc.update("insert into llm.gateway_budget_reservations "
          + "(reservation_id, function_key, period_start, owner_user_id, course_cohort_id, "
          + "status, reserved_calls, reserved_tokens, reserved_cost_usd) "
          + "values (?, 'EVALUATOR', ?, ?, ?, 'HELD', 1, 1000, 0.01)",
          legacyReservation, LocalDate.now(), legacyOwner, legacyCohort);

      // Migrar a V76 (completa)
      flyway(postgres).migrate();

      // Verificar que ahora owner_user_id es nullable
      assertThat(jdbc.queryForObject(
          "select is_nullable from information_schema.columns "
              + "where table_schema='llm' and table_name='gateway_budget_reservations' "
              + "and column_name='owner_user_id'", String.class)).isEqualTo("YES");

      // La fila legacy conserva su owner_user_id intacto
      assertThat(jdbc.queryForObject(
          "select owner_user_id from llm.gateway_budget_reservations where reservation_id = ?",
          UUID.class, legacyReservation)).isEqualTo(legacyOwner);

      // Insertar nueva reserva con owner_user_id NULL (sujeto por cohorte)
      UUID cohortOnlyReservation = UUID.randomUUID();
      UUID newCohort = UUID.randomUUID();
      // Después de V223 toda fila nueva debe traer organization_id.
      jdbc.update("insert into llm.gateway_budget_reservations "
          + "(reservation_id, function_key, period_start, owner_user_id, course_cohort_id, "
          + "status, reserved_calls, reserved_tokens, reserved_cost_usd, organization_id) "
          + "values (?, 'EVALUATOR', ?, NULL, ?, 'HELD', 1, 1000, 0.01, ?)",
          cohortOnlyReservation, LocalDate.now(), newCohort, UUID.randomUUID());

      assertThat(jdbc.queryForObject(
          "select owner_user_id from llm.gateway_budget_reservations where reservation_id = ?",
          UUID.class, cohortOnlyReservation)).isNull();
      assertThat(jdbc.queryForObject(
          "select course_cohort_id from llm.gateway_budget_reservations where reservation_id = ?",
          UUID.class, cohortOnlyReservation)).isEqualTo(newCohort);

      // Re-migrar para validar idempotencia
      flyway(postgres).migrate();
      assertThat(jdbc.queryForObject(
          "select count(*) from llm.gateway_budget_reservations", Integer.class)).isEqualTo(2);
    }
  }

  private static PostgreSQLContainer<?> newContainer() {
    return new PostgreSQLContainer<>(
        DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"));
  }

  private static Flyway flyway(PostgreSQLContainer<?> postgres) {
    return flyway(postgres, null);
  }

  private static Flyway flyway(PostgreSQLContainer<?> postgres, String target) {
    var configuration = Flyway.configure()
        .placeholders(java.util.Map.of("existing_data_organization_id", "a0000000-0000-4000-8000-000000000001")).dataSource(postgres.getJdbcUrl(), postgres.getUsername(),
        postgres.getPassword()).schemas("llm").defaultSchema("llm");
    if (target != null) {
      configuration.target(target);
    }
    return configuration.load();
  }

  private static JdbcTemplate jdbc(PostgreSQLContainer<?> postgres) {
    DataSource dataSource = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(),
        postgres.getPassword());
    return new JdbcTemplate(dataSource);
  }
}
