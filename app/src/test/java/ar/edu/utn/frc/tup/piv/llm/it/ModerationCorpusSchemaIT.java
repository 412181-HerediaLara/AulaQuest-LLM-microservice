package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;

/** MOD-H09 (H09-T03) contra la base real: lo que la migración V84 garantiza por sí sola. */
class ModerationCorpusSchemaIT extends AbstractIntegrationIT {
  private static final String INSERT_CASE =
      "insert into llm.moderation_corpus_cases (organization_id, case_ref, dataset, candidate,"
          + " candidate_normalized, category, expected_severity, expected_block)"
          + " values ('a0000000-0000-4000-8000-000000000001', ?, ?, 'hola', 'hola', 'colloquial',"
          + " ?, ?)";

  /** Quita los casos de prueba para no contaminar el export del golden set de otros ITs. */
  @AfterEach
  void removeTestCases() {
    jdbc.update("delete from llm.moderation_corpus_cases where case_ref like 't-%'");
  }

  @Test
  void aCaseIsStoredAndItsRefIsUniquePerDataset() {
    String ref = "t-" + UUID.randomUUID().toString().substring(0, 8);

    try {
      jdbc.update(INSERT_CASE, ref, "CALIBRATION", "BAJA", false);
      jdbc.update(INSERT_CASE, ref, "GOLDEN", "BAJA", false);

      assertThat(
              jdbc.queryForObject(
                  "select count(*) from llm.moderation_corpus_cases where case_ref = ?",
                  Integer.class,
                  ref))
          .isEqualTo(2);
      assertThatThrownBy(() -> jdbc.update(INSERT_CASE, ref, "CALIBRATION", "BAJA", false))
          .isInstanceOf(DataAccessException.class);
    } finally {
      // La base es compartida por toda la suite: un caso GOLDEN que quede acá
      // aparece en el export de ModerationCorpusExportIT y lo hace fallar.
      jdbc.update("delete from llm.moderation_corpus_cases where case_ref = ?", ref);
    }
  }

  @Test
  void expectedBlockMustMatchTheSeverity() {
    assertThatThrownBy(() -> jdbc.update(INSERT_CASE, "t-block-1", "CALIBRATION", "BAJA", true))
        .isInstanceOf(DataAccessException.class);
    assertThatThrownBy(() -> jdbc.update(INSERT_CASE, "t-block-2", "CALIBRATION", "ALTA", false))
        .isInstanceOf(DataAccessException.class);
  }

  @Test
  void aCaseRejectsAnUnknownDatasetAndMoreThanThreeContextMessages() {
    assertThatThrownBy(() -> jdbc.update(INSERT_CASE, "t-ds", "OTHER", "BAJA", false))
        .isInstanceOf(DataAccessException.class);
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "insert into llm.moderation_corpus_cases (organization_id, case_ref, dataset,"
                        + " candidate, candidate_normalized, context, category, expected_severity,"
                        + " expected_block) values ('a0000000-0000-4000-8000-000000000001', 't-ctx', 'CALIBRATION', 'hola', 'hola',"
                        + " '[{},{},{},{}]'::jsonb, 'colloquial', 'BAJA', false)"))
        .isInstanceOf(DataAccessException.class);
  }

  @Test
  void theAuditRowCannotBeChangedOrDeleted() {
    UUID id = UUID.randomUUID();
    jdbc.update(
        "insert into llm.moderation_corpus_audit (id, organization_id, corpus_version, action, case_id, case_ref,"
            + " dataset, reason) values (?, 'a0000000-0000-4000-8000-000000000001', 1, 'SEED', ?, 't-audit', 'CALIBRATION', 'seed v1')",
        id,
        UUID.randomUUID());

    assertThatThrownBy(
            () -> jdbc.update("update llm.moderation_corpus_audit set reason = 'x' where id = ?", id))
        .isInstanceOf(DataAccessException.class);
    assertThatThrownBy(() -> jdbc.update("delete from llm.moderation_corpus_audit where id = ?", id))
        .isInstanceOf(DataAccessException.class);
  }

  @Test
  void anAdminChangeNeedsAnActorAndAReason() {
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "insert into llm.moderation_corpus_audit (organization_id, corpus_version, action,"
                        + " case_id, case_ref, dataset, reason) values ('a0000000-0000-4000-8000-000000000001', 2, 'CREATE', ?, 't-a', 'CALIBRATION',"
                        + " 'porque sí')",
                    UUID.randomUUID()))
        .isInstanceOf(DataAccessException.class);
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "insert into llm.moderation_corpus_audit (organization_id, corpus_version, action,"
                        + " case_id, case_ref, dataset, actor, reason) values ('a0000000-0000-4000-8000-000000000001', 2, 'CREATE', ?, 't-b',"
                        + " 'CALIBRATION', ?, '   ')",
                    UUID.randomUUID(),
                    UUID.randomUUID()))
        .isInstanceOf(DataAccessException.class);
  }
}
