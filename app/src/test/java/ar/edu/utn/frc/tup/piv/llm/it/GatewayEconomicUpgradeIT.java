package ar.edu.utn.frc.tup.piv.llm.it;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** Upgrade real desde el esquema integrado de Picco; sin repair ni out-of-order. */
class GatewayEconomicUpgradeIT {
  @Test
  void upgradeFrom154PreservesHistoryAndWidensOnlyCorrelation() {
    try (var database = new PostgreSQLContainer<>(DockerImageName.parse("pgvector/pgvector:pg16")
        .asCompatibleSubstituteFor("postgres"))) {
      database.start();
      var baseline = Flyway.configure().dataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword())
          .schemas("llm").defaultSchema("llm").createSchemas(true).target("154").load();
      baseline.migrate();
      var jdbc = new JdbcTemplate(new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword()));
      var history = jdbc.queryForList("select version,checksum from llm.flyway_schema_history order by installed_rank");
      UUID id = UUID.randomUUID();
      jdbc.update("insert into llm.ai_call_log(id,occurred_at,function_key,provider,model,input_tokens,output_tokens,cost_usd,"
          + "latency_ms,outcome,attempts,request_id) values (?,clock_timestamp(),'TUTOR','synthetic','model',0,0,0,0,'OK',1,?)",
          id, "a".repeat(128));
      var combined = Flyway.configure().dataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword())
          .schemas("llm").defaultSchema("llm").load();
      // V155 (capacidad de request_id) y V156 (#209), que no toca ai_call_log.
      assertEquals(2, combined.migrate().migrationsExecuted);
      combined.validate();
      assertEquals(history, jdbc.queryForList("select version,checksum from llm.flyway_schema_history"
          + " where version is null or version not in ('155','156') order by installed_rank"));
      assertEquals("a".repeat(128), jdbc.queryForObject("select request_id from llm.ai_call_log where id = ?", String.class, id));
      assertEquals(java.util.List.of(200, 200), jdbc.queryForList("select character_maximum_length"
          + " from information_schema.columns where table_schema = 'llm' and column_name = 'request_id'"
          + " and table_name in ('ai_call_log','gateway_economic_operations') order by table_name", Integer.class));
      jdbc.update("update llm.ai_call_log set request_id = ? where id = ?", "b".repeat(200), id);
      assertEquals("b".repeat(200), jdbc.queryForObject("select request_id from llm.ai_call_log where id = ?", String.class, id));
      assertThrows(org.springframework.dao.DataIntegrityViolationException.class,
          () -> jdbc.update("update llm.ai_call_log set request_id = ? where id = ?", "c".repeat(201), id));
    }
  }

  @Test
  void upgradeFromDevelopPreservesCredentialCourseSelectionLegacyRowsAndChecksums() {
    try (var database = new PostgreSQLContainer<>(DockerImageName.parse("pgvector/pgvector:pg16")
        .asCompatibleSubstituteFor("postgres"))) {
      database.start();
      var baseline = Flyway.configure().dataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword())
          .schemas("llm").defaultSchema("llm").createSchemas(true).target("145").load();
      baseline.migrate();
      var jdbc = new JdbcTemplate(new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword()));
      UUID course = UUID.randomUUID();
      UUID credential = UUID.randomUUID();
      UUID deployment = UUID.randomUUID();
      UUID adapter = UUID.randomUUID();
      UUID legacy = UUID.randomUUID();
      jdbc.update("insert into llm.provider_credentials(id,provider_key,display_name,secret_mask,created_by_user_id,"
          + "scope,course_cohort_id,secret_source,secret_ref,secret_version)"
          + " values (?,'openai','synthetic','mask',?,'COURSE',?,'VAULT','synthetic/reference',1)",
          credential, UUID.randomUUID(), course);
      jdbc.update("insert into llm.model_adapters(id,provider,created_by_user_id) values (?,'synthetic-upgrade',?)",
          adapter, UUID.randomUUID());
      jdbc.update("insert into llm.model_deployments(id,adapter_id,model_id,model_version,credential_id,provider_key)"
          + " values (?,?,'synthetic-model','1',?,'openai')", deployment, adapter, credential);
      jdbc.update("insert into llm.course_function_model_config(course_cohort_id,function,model_deployment_id)"
          + " values (?,'tutor',?)", course, deployment);
      jdbc.update("insert into llm.ai_call_log(id,occurred_at,function_key,provider,model,input_tokens,output_tokens,"
          + "cost_usd,latency_ms,outcome,attempts,credential_id,credential_scope)"
          + " values (?,clock_timestamp(),'TUTOR','openai','synthetic-model',1,2,0.1,3,'OK',1,?,'COURSE')", legacy, credential);
      var history = jdbc.queryForList("select version,checksum from llm.flyway_schema_history where version in ('138','139','140','141','142','145') order by version");
      var expected = Map.of("credential_id", credential, "credential_scope", "COURSE", "input_tokens", 1,
          "output_tokens", 2, "cost_usd", new java.math.BigDecimal("0.10000000"));

      var combined = Flyway.configure().dataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword())
          .schemas("llm").defaultSchema("llm").load();
      // V146-V148 (economía durable), V149-V152 (keys por curso, #205), V153-V154 (auditoría RAG EP-09),
      // V155 (capacidad de request_id) y V156 (origen rules del tutor sin IA, #209).
      assertEquals(11, combined.migrate().migrationsExecuted);
      combined.validate();

      assertEquals(history, jdbc.queryForList("select version,checksum from llm.flyway_schema_history where version in ('138','139','140','141','142','145') order by version"));
      var row = jdbc.queryForMap("select credential_id,credential_scope::text,input_tokens,output_tokens,cost_usd"
          + " from llm.ai_call_log where id = ?", legacy);
      assertEquals(expected, row);
      assertEquals("LEGACY", jdbc.queryForObject("select attempt_state from llm.ai_call_log where id = ?", String.class, legacy));
      assertEquals(deployment, jdbc.queryForObject("select model_deployment_id from llm.course_function_model_config"
          + " where course_cohort_id = ? and function = 'tutor'", UUID.class, course));
      assertEquals("VAULT", jdbc.queryForObject("select secret_source::text from llm.provider_credentials where id = ?", String.class, credential));
      assertThrows(org.springframework.dao.DataIntegrityViolationException.class,
          () -> jdbc.update("update llm.provider_credentials set scope = 'GLOBAL' where id = ?", credential));
      assertTrue(combined.info().pending().length == 0);
    }
  }
}
