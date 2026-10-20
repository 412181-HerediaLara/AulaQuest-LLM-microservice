package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.GenerationRequestStore;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.Difficulty;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.DocumentRange;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationKind;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationSpec;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.MaterialScope;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.PlanRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionType;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Pedidos guardados antes del renombre: sus filas tienen SINGLE_WORD y
 * ESSAY, y sus huellas se calcularon con esos nombres.
 */
class JdbcGenerationRequestLegacyIT extends AbstractGenerationIT {

  private static final UUID DOCUMENT = UUID.fromString("11111111-1111-1111-1111-111111111111");

  @Autowired private GenerationRequestStore requestStore;

  @Test
  @DisplayName("un pedido guardado con SINGLE_WORD y ESSAY se lee con los tipos vigentes")
  void readsALegacyRequestWithTheCurrentTypes() {
    UUID key = UUID.randomUUID();
    insertLegacyRequest(key);

    var saved = requestStore.findByKey(COHORT, TEACHER, key).orElseThrow();

    assertThat(saved.request().spec().plan().typePercent())
        .containsEntry(QuestionType.SHORT_ANSWER, 50)
        .containsEntry(QuestionType.OPEN_ANSWER, 50);
  }

  @Test
  @DisplayName("la huella de la fila viene de los nombres anteriores y el replay la acepta")
  void theStoredFingerprintIsTheLegacyOneOfTheRebuiltSpec() {
    UUID key = UUID.randomUUID();
    insertLegacyRequest(key);

    var saved = requestStore.findByKey(COHORT, TEACHER, key).orElseThrow();

    assertThat(saved.request().spec().legacyFingerprint()).isEqualTo(saved.requestHash());
    assertThat(saved.request().spec().fingerprint()).isNotEqualTo(saved.requestHash());
  }

  // Fila tal como la dejaba la versión anterior: nombres viejos y su huella.
  private void insertLegacyRequest(UUID key) {
    jdbc.update(
        """
        insert into llm.generation_requests (
          id, course_cohort_id, requested_by, kind, status, total_questions,
          type_percent, difficulty_percent, documents, seed, idempotency_key,
          request_hash, attempts, finished_at
        ) values (
          ?, ?, ?, 'THEORY', 'READY', 2,
          '{"SINGLE_WORD": 50, "ESSAY": 50}'::jsonb, '{"EASY": 100}'::jsonb,
          '[{"document_id": "11111111-1111-1111-1111-111111111111"}]'::jsonb,
          12345, ?, ?, 1, now()
        )
        """,
        UUID.randomUUID(),
        COHORT,
        TEACHER,
        key,
        legacySpec().legacyFingerprint());
  }

  private static GenerationSpec legacySpec() {
    var plan =
        new PlanRequest(
            2,
            Map.of(QuestionType.SHORT_ANSWER, 50, QuestionType.OPEN_ANSWER, 50),
            Map.of(Difficulty.EASY, 100));
    var scope = new MaterialScope(List.of(new DocumentRange(DOCUMENT, null, null)), null);
    return new GenerationSpec(GenerationKind.THEORY, plan, scope, null, 12345L);
  }
}
