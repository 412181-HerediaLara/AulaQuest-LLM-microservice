package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** MOD-H09 (H09-T09): si el servidor falla a mitad de un cambio, no queda nada a medias. Una
 * alta es caso + auditoría + versión nueva, o nada. La falla se provoca en la base de pruebas con
 * un disparador que rechaza la fila de auditoría, así el test usa el contexto compartido (un
 * contexto propio gastaría otro pool de conexiones del Postgres común). */
class ModerationCorpusAtomicityIT extends AbstractIntegrationIT {
  private static final String FAILING_REASON = "falla simulada";

  @BeforeEach
  void breakTheAuditInsert() {
    jdbc.execute(
        "create or replace function llm.fail_corpus_audit_for_test() returns trigger"
            + " language plpgsql as $$ begin if new.reason = '"
            + FAILING_REASON
            + "' then raise exception 'falla simulada del test'; end if; return new; end; $$");
    jdbc.execute(
        "create trigger fail_corpus_audit_for_test before insert on llm.moderation_corpus_audit"
            + " for each row execute function llm.fail_corpus_audit_for_test()");
  }

  @AfterEach
  void repair() {
    jdbc.execute("drop trigger if exists fail_corpus_audit_for_test on llm.moderation_corpus_audit");
    jdbc.execute("drop function if exists llm.fail_corpus_audit_for_test()");
  }

  private static MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder request) {
    return request
        .header("X-Principal-Type", "service")
        .header("X-Service-Id", "backoffice-service")
        .header("X-Service-Scopes", "llm.moderation-corpus.manage")
        .header("X-Delegated-User", TEACHER.toString())
        .header("X-Actor-Id", TEACHER.toString())
        .header("X-User-Roles", "ADMIN")
        .contentType(MediaType.APPLICATION_JSON);
  }

  private int count(String table) {
    return jdbc.queryForObject("select count(*) from llm." + table, Integer.class);
  }

  private int version() {
    return jdbc.queryForObject(
        "select coalesce(max(corpus_version), 1) from llm.moderation_corpus_audit", Integer.class);
  }

  @Test
  void aFailureWhileAuditingRollsBackTheNewCaseAndDoesNotAdvanceTheVersion() throws Exception {
    int cases = count("moderation_corpus_cases");
    int audits = count("moderation_corpus_audit");
    int version = version();
    Map<String, Object> body =
        Map.of(
            "candidate", "se cae la base " + UUID.randomUUID(),
            "category", "self_directed",
            "expected_severity", "LOW",
            "expected_block", false,
            "reason", FAILING_REASON);

    assertThatThrownBy(
            () ->
                mvc.perform(
                    admin(post("/api/llm/admin/moderation/corpus/cases"))
                        .content(json.writeValueAsString(body))))
        .hasRootCauseInstanceOf(java.sql.SQLException.class);

    assertThat(count("moderation_corpus_cases")).isEqualTo(cases);
    assertThat(count("moderation_corpus_audit")).isEqualTo(audits);
    assertThat(version()).isEqualTo(version);
  }
}
