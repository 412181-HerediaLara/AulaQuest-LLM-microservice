package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * AC-15: Verifica que la migración V163 aplique sobre la base de Testcontainers,
 * que el CHECK acepte DEFERRED_NO_AI y rechace un estado inválido (FOO),
 * y que la columna no_ai_result_reported exista con default false.
 */
@DisplayName("V163 — Migración de estado DEFERRED_NO_AI y columna no_ai_result_reported")
class V163MigrationIT extends AbstractIntegrationIT {

  private final UUID testJobId = UUID.randomUUID();
  private final UUID testCohortId = UUID.randomUUID();

  @AfterEach
  void cleanUp() {
    jdbc.update("delete from llm.rag_ingestion_jobs where id = ?", testJobId);
  }

  @Test
  void migrationV163IsAppliedSuccessfully() {
    Integer count = jdbc.queryForObject(
        "select count(*) from llm.flyway_schema_history where version = '163' and success = true",
        Integer.class);
    assertThat(count).isEqualTo(1);
  }

  @Test
  void columnNoAiResultReportedExistsWithDefaultFalse() {
    Integer columnExists = jdbc.queryForObject(
        "select count(*) from information_schema.columns where table_schema = 'llm'"
            + " and table_name = 'rag_ingestion_jobs' and column_name = 'no_ai_result_reported'",
        Integer.class);
    assertThat(columnExists).isEqualTo(1);

    String isNullable = jdbc.queryForObject(
        "select is_nullable from information_schema.columns where table_schema = 'llm'"
            + " and table_name = 'rag_ingestion_jobs' and column_name = 'no_ai_result_reported'",
        String.class);
    assertThat(isNullable).isEqualTo("NO");

    String defaultValue = jdbc.queryForObject(
        "select column_default from information_schema.columns where table_schema = 'llm'"
            + " and table_name = 'rag_ingestion_jobs' and column_name = 'no_ai_result_reported'",
        String.class);
    assertThat(defaultValue).contains("false");
  }

  @Test
  void indexOnDeferredJobsExists() {
    Integer indexExists = jdbc.queryForObject(
        "select count(*) from pg_indexes where schemaname = 'llm'"
            + " and tablename = 'rag_ingestion_jobs' and indexname = 'rag_ingestion_jobs_deferred_no_ai_idx'",
        Integer.class);
    assertThat(indexExists).isEqualTo(1);
  }

  @Test
  void checkConstraintAcceptsDeferredNoAiStateAndDefaultsNoAiResultReportedToFalse() {
    jdbc.update(
        "insert into llm.rag_ingestion_jobs ("
            + " id, course_cohort_id, content_id, version, source_type, url,"
            + " traceparent, request_id, state"
            + ") values (?, ?, ?, 1, 'LINK', 'https://example.com/mat', 'tp', 'req', 'DEFERRED_NO_AI')",
        testJobId,
        testCohortId,
        "content-v163-test");

    String state = jdbc.queryForObject(
        "select state from llm.rag_ingestion_jobs where id = ?",
        String.class,
        testJobId);
    assertThat(state).isEqualTo("DEFERRED_NO_AI");

    Boolean noAiReported = jdbc.queryForObject(
        "select no_ai_result_reported from llm.rag_ingestion_jobs where id = ?",
        Boolean.class,
        testJobId);
    assertThat(noAiReported).isFalse();
  }

  @Test
  void checkConstraintRejectsInvalidStateFoo() {
    assertThatThrownBy(() ->
        jdbc.update(
            "insert into llm.rag_ingestion_jobs ("
                + " id, course_cohort_id, content_id, version, source_type, url,"
                + " traceparent, request_id, state"
                + ") values (?, ?, ?, 1, 'LINK', 'https://example.com/mat', 'tp', 'req', 'FOO')",
            testJobId,
            testCohortId,
            "content-v163-invalid")
    ).isInstanceOf(DataIntegrityViolationException.class);
  }
}
