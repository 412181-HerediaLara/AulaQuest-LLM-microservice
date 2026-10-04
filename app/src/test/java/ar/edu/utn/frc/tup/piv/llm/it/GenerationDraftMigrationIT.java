package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * EP-11·H03 / T2: verifica la aplicación de la migración V52 y las restricciones de integridad
 * en PostgreSQL para borradores, preguntas por versión y auditoría de revisiones.
 */
class GenerationDraftMigrationIT extends AbstractGenerationIT {

  private UUID insertReadyRequest(UUID requestId) {
    jdbc.update(
        """
        insert into llm.generation_requests (
          id, course_cohort_id, requested_by, kind, status, total_questions,
          type_percent, difficulty_percent, documents, seed, idempotency_key,
          request_hash, attempts, finished_at
        ) values (
          ?, ?, ?, 'THEORY', 'READY', 2,
          '{"MULTIPLE_CHOICE": 100}'::jsonb, '{"EASY": 100}'::jsonb,
          '[{"document_id": "11111111-1111-1111-1111-111111111111"}]'::jsonb,
          12345, ?, ?, 1, now()
        )
        """,
        requestId,
        COHORT,
        TEACHER,
        UUID.randomUUID(),
        UUID.randomUUID().toString().replace("-", ""));
    return requestId;
  }

  @Test
  @DisplayName("V52: permite una única versión en estado IN_REVIEW por pedido")
  void allowsOnlyOneInReviewVersionPerRequest() {
    UUID requestId = insertReadyRequest(UUID.randomUUID());
    UUID draft1 = UUID.randomUUID();
    UUID draft2 = UUID.randomUUID();

    jdbc.update(
        """
        insert into llm.generation_drafts (
          id, generation_request_id, course_cohort_id, version, status, created_by
        ) values (?, ?, ?, 1, 'IN_REVIEW', ?)
        """,
        draft1,
        requestId,
        COHORT,
        TEACHER);

    assertThatThrownBy(
            () ->
                jdbc.update(
                    """
                    insert into llm.generation_drafts (
                      id, generation_request_id, course_cohort_id, version, status, created_by
                    ) values (?, ?, ?, 2, 'IN_REVIEW', ?)
                    """,
                    draft2,
                    requestId,
                    COHORT,
                    TEACHER))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  @DisplayName("V52: previene duplicar la misma versión para un pedido (UNIQUE version)")
  void uniqueRequestVersionConstraint() {
    UUID requestId = insertReadyRequest(UUID.randomUUID());
    UUID draft1 = UUID.randomUUID();
    UUID draft2 = UUID.randomUUID();

    jdbc.update(
        """
        insert into llm.generation_drafts (
          id, generation_request_id, course_cohort_id, version, status, created_by, approved_at
        ) values (?, ?, ?, 1, 'APPROVED', ?, now())
        """,
        draft1,
        requestId,
        COHORT,
        TEACHER);

    assertThatThrownBy(
            () ->
                jdbc.update(
                    """
                    insert into llm.generation_drafts (
                      id, generation_request_id, course_cohort_id, version, status, created_by, approved_at
                    ) values (?, ?, ?, 1, 'APPROVED', ?, now())
                    """,
                    draft2,
                    requestId,
                    COHORT,
                    TEACHER))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  @DisplayName("V52: check constraint de aprobación exige coherencia en approved_at")
  void approvedStatusCheckConstraint() {
    UUID requestId = insertReadyRequest(UUID.randomUUID());

    // APPROVED sin approved_at falla
    assertThatThrownBy(
            () ->
                jdbc.update(
                    """
                    insert into llm.generation_drafts (
                      id, generation_request_id, course_cohort_id, version, status, created_by
                    ) values (?, ?, ?, 1, 'APPROVED', ?)
                    """,
                    UUID.randomUUID(),
                    requestId,
                    COHORT,
                    TEACHER))
        .isInstanceOf(DataIntegrityViolationException.class);

    // IN_REVIEW con approved_at falla
    assertThatThrownBy(
            () ->
                jdbc.update(
                    """
                    insert into llm.generation_drafts (
                      id, generation_request_id, course_cohort_id, version, status, created_by, approved_at
                    ) values (?, ?, ?, 1, 'IN_REVIEW', ?, now())
                    """,
                    UUID.randomUUID(),
                    requestId,
                    COHORT,
                    TEACHER))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  @DisplayName("V52: restricciones de preguntas (tope de 3 regeneraciones, statement no nulo en APPROVED)")
  void draftQuestionConstraints() {
    UUID requestId = insertReadyRequest(UUID.randomUUID());
    UUID draftId = UUID.randomUUID();

    jdbc.update(
        """
        insert into llm.generation_drafts (
          id, generation_request_id, course_cohort_id, version, status, created_by
        ) values (?, ?, ?, 1, 'IN_REVIEW', ?)
        """,
        draftId,
        requestId,
        COHORT,
        TEACHER);

    UUID fragmentId = UUID.randomUUID();
    UUID documentId = UUID.randomUUID();

    // regenerations_used > 3 falla
    assertThatThrownBy(
            () ->
                jdbc.update(
                    """
                    insert into llm.generation_draft_questions (
                      id, draft_id, course_cohort_id, position, question_type, difficulty,
                      statement, answer, review_status, regenerations_used,
                      source_fragment_id, source_document_id, source_document_name,
                      source_page_number, source_chunk_index, source_text
                    ) values (
                      ?, ?, ?, 1, 'MULTIPLE_CHOICE', 'EASY',
                      'Pregunta 1', '{"correct_option_index": 0}'::jsonb, 'PENDING', 4,
                      ?, ?, 'doc.pdf', 1, 0, 'fragmento de prueba'
                    )
                    """,
                    UUID.randomUUID(),
                    draftId,
                    COHORT,
                    fragmentId,
                    documentId))
        .isInstanceOf(DataIntegrityViolationException.class);

    // review_status APPROVED con statement null falla
    assertThatThrownBy(
            () ->
                jdbc.update(
                    """
                    insert into llm.generation_draft_questions (
                      id, draft_id, course_cohort_id, position, question_type, difficulty,
                      statement, answer, review_status, regenerations_used,
                      source_fragment_id, source_document_id, source_document_name,
                      source_page_number, source_chunk_index, source_text
                    ) values (
                      ?, ?, ?, 1, 'MULTIPLE_CHOICE', 'EASY',
                      null, null, 'APPROVED', 0,
                      ?, ?, 'doc.pdf', 1, 0, 'fragmento de prueba'
                    )
                    """,
                    UUID.randomUUID(),
                    draftId,
                    COHORT,
                    fragmentId,
                    documentId))
        .isInstanceOf(DataIntegrityViolationException.class);

    // posición duplicada en el mismo borrador falla
    jdbc.update(
        """
        insert into llm.generation_draft_questions (
          id, draft_id, course_cohort_id, position, question_type, difficulty,
          statement, answer, review_status, regenerations_used,
          source_fragment_id, source_document_id, source_document_name,
          source_page_number, source_chunk_index, source_text
        ) values (
          ?, ?, ?, 1, 'MULTIPLE_CHOICE', 'EASY',
          'Pregunta 1', '{"correct_option_index": 0}'::jsonb, 'PENDING', 0,
          ?, ?, 'doc.pdf', 1, 0, 'fragmento de prueba'
        )
        """,
        UUID.randomUUID(),
        draftId,
        COHORT,
        fragmentId,
        documentId);

    assertThatThrownBy(
            () ->
                jdbc.update(
                    """
                    insert into llm.generation_draft_questions (
                      id, draft_id, course_cohort_id, position, question_type, difficulty,
                      statement, answer, review_status, regenerations_used,
                      source_fragment_id, source_document_id, source_document_name,
                      source_page_number, source_chunk_index, source_text
                    ) values (
                      ?, ?, ?, 1, 'MULTIPLE_CHOICE', 'EASY',
                      'Pregunta 1 bis', '{"correct_option_index": 0}'::jsonb, 'PENDING', 0,
                      ?, ?, 'doc.pdf', 1, 0, 'fragmento de prueba'
                    )
                    """,
                    UUID.randomUUID(),
                    draftId,
                    COHORT,
                    fragmentId,
                    documentId))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  @DisplayName("V52: permite nueva versión tras aprobación sin alterar la versión previa")
  void createsNewVersionAfterApprovalWithoutModifyingPrevious() {
    UUID requestId = insertReadyRequest(UUID.randomUUID());
    UUID draft1 = UUID.randomUUID();
    UUID draft2 = UUID.randomUUID();
    Instant approvalTime = Instant.now();

    jdbc.update(
        """
        insert into llm.generation_drafts (
          id, generation_request_id, course_cohort_id, version, status, created_by,
          approved_by, approved_at, approved_count, discarded_count
        ) values (?, ?, ?, 1, 'APPROVED', ?, ?, ?, 1, 0)
        """,
        draft1,
        requestId,
        COHORT,
        TEACHER,
        TEACHER,
        Timestamp.from(approvalTime));

    jdbc.update(
        """
        insert into llm.generation_drafts (
          id, generation_request_id, course_cohort_id, version, status, based_on_version, created_by
        ) values (?, ?, ?, 2, 'IN_REVIEW', 1, ?)
        """,
        draft2,
        requestId,
        COHORT,
        TEACHER);

    // Verificamos que v1 sigue existiendo inmutable y v2 está IN_REVIEW
    String v1Status =
        jdbc.queryForObject(
            "select status from llm.generation_drafts where id = ?", String.class, draft1);
    String v2Status =
        jdbc.queryForObject(
            "select status from llm.generation_drafts where id = ?", String.class, draft2);
    Integer v2BasedOn =
        jdbc.queryForObject(
            "select based_on_version from llm.generation_drafts where id = ?",
            Integer.class,
            draft2);

    assertThat(v1Status).isEqualTo("APPROVED");
    assertThat(v2Status).isEqualTo("IN_REVIEW");
    assertThat(v2BasedOn).isEqualTo(1);
  }
}
