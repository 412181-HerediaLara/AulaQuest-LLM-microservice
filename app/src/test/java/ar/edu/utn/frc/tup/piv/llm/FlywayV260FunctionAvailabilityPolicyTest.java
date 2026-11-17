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

/** M2 (V260) sobre una base V259 con datos: las funciones apagadas pasan a OFF, las encendidas no generan fila,
 * los CHECK de la política se cumplen y el historial no admite UPDATE ni DELETE. */
class FlywayV260FunctionAvailabilityPolicyTest {
  private static final UUID DEFAULT_ORG = UUID.fromString("a0000000-0000-4000-8000-000000000001");
  private static final UUID ORG_B = UUID.fromString("b0000000-0000-4000-8000-00000000000b");

  @Test
  void backfillsOnlyTheSwitchedOffFunctionsAndEnforcesTheChecks() {
    try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(
        DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"))) {
      postgres.start();
      flyway(postgres, "259").migrate();
      JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
          postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
      seedConfig(jdbc, DEFAULT_ORG, "tutor", false);
      seedConfig(jdbc, DEFAULT_ORG, "evaluator", true);
      seedConfig(jdbc, DEFAULT_ORG, "generator", false);
      seedConfig(jdbc, ORG_B, "moderator", false);
      seedConfig(jdbc, ORG_B, "tutor", true);
      UUID course = UUID.randomUUID();
      jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)", course, ORG_B);
      jdbc.update("insert into llm.course_function_model_config (course_cohort_id, function, model_deployment_id,"
          + " enabled) select ?, 'evaluator', model_deployment_id, false from llm.function_model_config"
          + " where organization_id = ? limit 1", course, ORG_B);

      // Hasta V260: V276 le da modo propio al agente y lo cubre AgentOwnPolicyMigrationIT.
      flyway(postgres, "260").migrate();

      assertThat(rows(jdbc)).as("solo las apagadas de function_model_config; las de curso no se tocan")
          .containsExactlyInAnyOrder(DEFAULT_ORG + "/tutor/OFF/true", DEFAULT_ORG + "/generator/OFF/false",
              ORG_B + "/moderator/OFF/true");
      assertThat(jdbc.queryForObject("select count(*) from llm.function_availability_policy_history", Integer.class))
          .as("el backfill no escribe historial").isZero();
      assertThat(jdbc.queryForObject("select col_description('llm.function_model_config'::regclass, "
          + "(select attnum from pg_attribute where attrelid='llm.function_model_config'::regclass "
          + "and attname='enabled'))", String.class)).as("comentario").contains("Deprecado");

      checksAreEnforced(jdbc);
      historyIsAppendOnly(jdbc);
      spendLedgerAndRoutingReason(jdbc);
    }
  }

  private static void checksAreEnforced(JdbcTemplate jdbc) {
    assertRejected(jdbc, "social_moderation rechazada", insert("'social_moderation'", "'OFF'", "true", "null", "null"));
    assertRejected(jdbc, "social_moderation_queue rechazada",
        insert("'social_moderation_queue'", "'OFF'", "true", "null", "null"));
    assertRejected(jdbc, "AGENT con modo rechazado", insert("'agent'", "'OFF'", "true", "null", "null"));
    assertRejected(jdbc, "otra función sin modo rechazada", insert("'evaluator'", "null", "true", "null", "null"));
    assertRejected(jdbc, "tope sin respaldo", insert("'evaluator'", "'OFF'", "false", "5", "'MONTH'"));
    assertRejected(jdbc, "tope sin período", insert("'evaluator'", "'OFF'", "true", "5", "null"));
    assertRejected(jdbc, "período inválido", insert("'evaluator'", "'OFF'", "true", "5", "'YEAR'"));
    assertRejected(jdbc, "modo inválido", insert("'evaluator'", "'MAYBE'", "true", "null", "null"));
    assertRejected(jdbc, "pendiente a medias", "insert into llm.function_availability_policy (organization_id,"
        + " function, mode, pending_mode) values ('" + ORG_B + "', 'evaluator', 'ORGANIZATION', 'OFF')");
    assertRejected(jdbc, "pendiente sin modo", "insert into llm.function_availability_policy (organization_id,"
        + " function, mode, pending_effective_at) values ('" + ORG_B + "', 'evaluator', 'ORGANIZATION', now())");

    jdbc.update(insert("'agent'", "null", "true", "null", "null"));
    jdbc.update("insert into llm.function_availability_policy (organization_id, function, mode, pending_mode,"
        + " pending_effective_at, pending_requested_by, pending_requested_at) values (?, 'embedding', 'ORGANIZATION',"
        + " 'OFF', now(), ?, now())", ORG_B, UUID.randomUUID());
    assertThat(rows(jdbc)).as("AGENT sin modo y un pendiente completo sí se aceptan")
        .contains(ORG_B + "/agent/null/true", ORG_B + "/embedding/ORGANIZATION/true");
  }

  private static void historyIsAppendOnly(JdbcTemplate jdbc) {
    jdbc.update("insert into llm.function_availability_policy_history (organization_id, function, action, new_mode,"
        + " fallback_to_org, reason) values (?, 'tutor', 'CHANGED', 'OFF', true, 'motivo')", ORG_B);

    assertRejected(jdbc, "UPDATE del historial", "update llm.function_availability_policy_history set reason='x'");
    assertRejected(jdbc, "DELETE del historial", "delete from llm.function_availability_policy_history");
    assertRejected(jdbc, "acción inválida", "insert into llm.function_availability_policy_history (organization_id,"
        + " function, action, fallback_to_org, reason) values ('" + ORG_B + "', 'tutor', 'DELETED', true, 'x')");
    assertRejected(jdbc, "historial de moderación social", "insert into llm.function_availability_policy_history"
        + " (organization_id, function, action, fallback_to_org, reason)"
        + " values ('" + ORG_B + "', 'social_moderation', 'CHANGED', true, 'x')");
  }

  private static void spendLedgerAndRoutingReason(JdbcTemplate jdbc) {
    UUID course = UUID.randomUUID();
    jdbc.update("insert into llm.course_fallback_spend (organization_id, course_cohort_id, function, period_key,"
        + " spent_usd, reserved_usd, cap_usd) values (?, ?, 'tutor', '2026-11', 1, 1, 2)", ORG_B, course);
    assertRejected(jdbc, "gasto + reserva por encima del tope", "update llm.course_fallback_spend set"
        + " reserved_usd = 1.5 where course_cohort_id = '" + course + "'");
    jdbc.update("insert into llm.course_fallback_spend (organization_id, course_cohort_id, function, period_key,"
        + " spent_usd, reserved_usd) values (?, ?, 'tutor', '2026-11', 100, 100)", ORG_B, UUID.randomUUID());

    assertRejected(jdbc, "routing_reason inválido", "insert into llm.ai_call_log (occurred_at, function_key, provider,"
        + " model, cost_usd, routing_reason) values (now(), 'tutor', 'p', 'm', 0, 'OTHER')");
    assertThat(jdbc.queryForObject("select is_nullable from information_schema.columns where table_schema='llm'"
        + " and table_name='ai_call_log' and column_name='routing_reason'", String.class)).as("nullable").isEqualTo("YES");
  }

  private static String insert(String function, String mode, String fallback, String cap, String period) {
    return "insert into llm.function_availability_policy (organization_id, function, mode, fallback_to_org,"
        + " fallback_cap_usd, fallback_cap_period) values ('" + ORG_B + "', " + function + ", " + mode + ", "
        + fallback + ", " + cap + ", " + period + ")";
  }

  private static void assertRejected(JdbcTemplate jdbc, String why, String sql) {
    assertThatThrownBy(() -> jdbc.execute(sql)).as(why).isInstanceOf(DataAccessException.class);
  }

  private static List<String> rows(JdbcTemplate jdbc) {
    return jdbc.query("select organization_id || '/' || function || '/' || coalesce(mode, 'null') || '/'"
        + " || fallback_to_org from llm.function_availability_policy", (rs, n) -> rs.getString(1));
  }

  private static void seedConfig(JdbcTemplate jdbc, UUID organization, String function, boolean enabled) {
    UUID credential = jdbc.queryForObject(
        "insert into llm.provider_credentials (provider_key, display_name, encrypted_secrets, secret_nonce,"
            + " secret_mask, created_by_user_id, scope, organization_id) values ('fake', ?, ?, ?, 'x', ?, 'GLOBAL', ?)"
            + " returning id", UUID.class, UUID.randomUUID().toString(), new byte[] {0}, new byte[] {0},
        UUID.randomUUID(), organization);
    UUID deployment = jdbc.queryForObject(
        "insert into llm.model_deployments (id, credential_id, provider_key, adapter_version, model_id,"
            + " model_version, capabilities) values (gen_random_uuid(), ?, 'fake', '1', ?, '1', '{}'::jsonb)"
            + " returning id", UUID.class, credential, "m" + UUID.randomUUID());
    jdbc.update("insert into llm.function_model_config (organization_id, function, model_deployment_id, enabled)"
        + " values (?, ?, ?, ?)", organization, function, deployment, enabled);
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
