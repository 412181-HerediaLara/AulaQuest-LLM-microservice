package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Pruebas unitarias de las invariantes y reglas de dominio de revisión de borradores (A1 / D7-D15).
 */
class ReviewDraftTest {

  private final UUID requestId = UUID.randomUUID();
  private final UUID cohortId = UUID.randomUUID();
  private final UUID teacherId = UUID.randomUUID();
  private final UUID documentId = UUID.randomUUID();
  private final SourceFragment source = GeneratorFixtures.fragment(documentId, "doc.pdf", 1, 0);

  @Test
  @DisplayName("D9: no permite aprobar el borrador con preguntas pendientes de revisión")
  void approvalRequiresCompleteness() {
    ReviewedQuestion q1 = GeneratorFixtures.reviewedQuestion(1, ReviewStatus.APPROVED, source);
    ReviewedQuestion q2 = GeneratorFixtures.reviewedQuestion(2, ReviewStatus.PENDING, source);
    ReviewDraft draft = GeneratorFixtures.reviewDraft(requestId, cohortId, teacherId, List.of(q1, q2));

    assertThatThrownBy(() -> draft.approve(teacherId, Instant.now(), Set.of(documentId), false))
        .isInstanceOf(PendingQuestionsException.class)
        .satisfies(
            e ->
                assertThat(((PendingQuestionsException) e).pendingQuestionIds())
                    .containsExactly(q2.id()));
  }

  @Test
  @DisplayName("D10: no permite aprobar el borrador si todas las preguntas fueron descartadas")
  void approvalRequiresAtLeastOneApproved() {
    ReviewedQuestion q1 = GeneratorFixtures.reviewedQuestion(1, ReviewStatus.DISCARDED, source);
    ReviewedQuestion q2 = GeneratorFixtures.reviewedQuestion(2, ReviewStatus.DISCARDED, source);
    ReviewDraft draft = GeneratorFixtures.reviewDraft(requestId, cohortId, teacherId, List.of(q1, q2));

    assertThatThrownBy(() -> draft.approve(teacherId, Instant.now(), Set.of(documentId), false))
        .isInstanceOf(NoApprovedQuestionsException.class)
        .hasMessageContaining("al menos una pregunta aprobada");
  }

  @Test
  @DisplayName("D14: una versión aprobada es inmutable ante edición, revisión o regeneración")
  void approvedVersionIsImmutable() {
    ReviewedQuestion q1 = GeneratorFixtures.reviewedQuestion(1, ReviewStatus.APPROVED, source);
    ReviewDraft draft =
        GeneratorFixtures.reviewDraft(requestId, cohortId, teacherId, List.of(q1))
            .approve(teacherId, Instant.now(), Set.of(documentId), false);

    assertThatThrownBy(() -> draft.reviewQuestion(q1.id(), ReviewStatus.DISCARDED))
        .isInstanceOf(DraftNotEditableException.class);

    QuestionEdit edit =
        new QuestionEdit("Nuevo enunciado", new QuestionAnswer.Choice(List.of("A", "B"), 0));
    assertThatThrownBy(() -> draft.editQuestion(q1.id(), edit))
        .isInstanceOf(DraftNotEditableException.class);

    GeneratedQuestion reg =
        new GeneratedQuestion(
            "Regenerada",
            new QuestionAnswer.Choice(List.of("A", "B"), 0),
            Difficulty.MEDIUM,
            source);
    assertThatThrownBy(() -> draft.regenerateQuestion(q1.id(), reg))
        .isInstanceOf(DraftNotEditableException.class);
  }

  @Test
  @DisplayName("D8: una pregunta fallida no puede aprobarse, pero sí descartarse o regenerarse")
  void failedQuestionCannotBeApproved() {
    ReviewedQuestion failed = GeneratorFixtures.failedReviewedQuestion(1, source);
    ReviewDraft draft = GeneratorFixtures.reviewDraft(requestId, cohortId, teacherId, List.of(failed));

    // Intento de aprobar la pregunta fallida falla
    assertThatThrownBy(() -> draft.reviewQuestion(failed.id(), ReviewStatus.APPROVED))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("falló");

    // Descartarla sí está permitido
    ReviewDraft discardedDraft = draft.reviewQuestion(failed.id(), ReviewStatus.DISCARDED);
    assertThat(discardedDraft.question(failed.id()).reviewStatus()).isEqualTo(ReviewStatus.DISCARDED);
  }

  @Test
  @DisplayName("D13: editar una pregunta aprobada o descartada la devuelve a PENDING y marca edited=true")
  void editingReturnsQuestionToPending() {
    ReviewedQuestion q1 = GeneratorFixtures.reviewedQuestion(1, ReviewStatus.APPROVED, source);
    ReviewDraft draft = GeneratorFixtures.reviewDraft(requestId, cohortId, teacherId, List.of(q1));

    QuestionEdit edit =
        new QuestionEdit(
            "Enunciado corregido",
            new QuestionAnswer.Choice(List.of("Opción 1", "Opción 2"), 1));

    ReviewDraft updatedDraft = draft.editQuestion(q1.id(), edit);
    ReviewedQuestion updated = updatedDraft.question(q1.id());

    assertThat(updated.reviewStatus()).isEqualTo(ReviewStatus.PENDING);
    assertThat(updated.edited()).isTrue();
    assertThat(updated.statement()).isEqualTo("Enunciado corregido");
    assertThat(updatedDraft.pendingCount()).isEqualTo(1);
    assertThat(updatedDraft.approvedCount()).isZero();
  }

  @Test
  @DisplayName("D7 y D16: regenerar consume intentos hasta el tope de 3; el 4to intento falla")
  void regenerationsAreLimitedToThree() {
    ReviewedQuestion q1 = GeneratorFixtures.reviewedQuestion(1, ReviewStatus.PENDING, source);
    ReviewDraft draft = GeneratorFixtures.reviewDraft(requestId, cohortId, teacherId, List.of(q1));

    GeneratedQuestion newQ =
        new GeneratedQuestion(
            "Pregunta regenerada",
            new QuestionAnswer.Choice(List.of("A", "B"), 0),
            Difficulty.MEDIUM,
            source);

    ReviewDraft draft1 = draft.regenerateQuestion(q1.id(), newQ);
    assertThat(draft1.question(q1.id()).regenerationsUsed()).isEqualTo(1);
    assertThat(draft1.question(q1.id()).regenerationsLeft()).isEqualTo(2);

    ReviewDraft draft2 = draft1.regenerateQuestion(q1.id(), newQ);
    assertThat(draft2.question(q1.id()).regenerationsUsed()).isEqualTo(2);

    ReviewDraft draft3 = draft2.regenerateQuestion(q1.id(), newQ);
    assertThat(draft3.question(q1.id()).regenerationsUsed()).isEqualTo(3);
    assertThat(draft3.question(q1.id()).regenerationsLeft()).isZero();

    assertThatThrownBy(() -> draft3.regenerateQuestion(q1.id(), newQ))
        .isInstanceOf(RegenerationLimitReachedException.class);
  }

  @Test
  @DisplayName("D11: fuentes retiradas bloquean la aprobación salvo confirmación explícita")
  void retiredSourcesBlockApprovalUnlessAcknowledged() {
    ReviewedQuestion q1 = GeneratorFixtures.reviewedQuestion(1, ReviewStatus.APPROVED, source);
    ReviewDraft draft = GeneratorFixtures.reviewDraft(requestId, cohortId, teacherId, List.of(q1));

    // El documento activo es otro distinto a documentId
    UUID otherDocId = UUID.randomUUID();
    Set<UUID> activeDocs = Set.of(otherDocId);

    // Sin confirmación falla
    assertThatThrownBy(() -> draft.approve(teacherId, Instant.now(), activeDocs, false))
        .isInstanceOf(RetiredSourcesException.class)
        .satisfies(
            e ->
                assertThat(((RetiredSourcesException) e).affectedQuestionIds())
                    .containsExactly(q1.id()));

    // Con acknowledgeRetiredSources = true aprueba correctamente
    ReviewDraft approved = draft.approve(teacherId, Instant.now(), activeDocs, true);
    assertThat(approved.status()).isEqualTo(DraftStatus.APPROVED);
    assertThat(approved.approvedBy()).isEqualTo(teacherId);
  }

  @Test
  @DisplayName("D15: la versión nueva conserva el estado de revisión y el contador de regeneraciones")
  void newVersionPreservesQuestionStateAndCounters() {
    ReviewedQuestion q1 = GeneratorFixtures.reviewedQuestion(1, ReviewStatus.APPROVED, source);
    ReviewedQuestion q2 = GeneratorFixtures.reviewedQuestion(2, ReviewStatus.DISCARDED, source);

    // q1 consumió 2 regeneraciones
    q1 =
        q1.withRegeneration(
            new GeneratedQuestion(
                q1.statement(), q1.answer(), q1.difficulty(), q1.source()),
            2);
    q1 = q1.withStatus(ReviewStatus.APPROVED);

    ReviewDraft draft =
        GeneratorFixtures.reviewDraft(requestId, cohortId, teacherId, List.of(q1, q2))
            .approve(teacherId, Instant.now(), Set.of(documentId), false);

    UUID newDraftId = UUID.randomUUID();
    UUID newTeacher = UUID.randomUUID();
    ReviewDraft v2 = draft.createNextVersion(newDraftId, newTeacher, Instant.now());

    assertThat(v2.id()).isEqualTo(newDraftId);
    assertThat(v2.version()).isEqualTo(2);
    assertThat(v2.basedOnVersion()).isEqualTo(1);
    assertThat(v2.status()).isEqualTo(DraftStatus.IN_REVIEW);
    assertThat(v2.createdBy()).isEqualTo(newTeacher);
    assertThat(v2.approvedBy()).isNull();
    assertThat(v2.approvedAt()).isNull();

    // Las preguntas conservan su estado y contador
    assertThat(v2.questions()).hasSize(2);
    ReviewedQuestion v2Q1 = v2.questions().get(0);
    assertThat(v2Q1.position()).isEqualTo(1);
    assertThat(v2Q1.reviewStatus()).isEqualTo(ReviewStatus.APPROVED);
    assertThat(v2Q1.regenerationsUsed()).isEqualTo(2);

    ReviewedQuestion v2Q2 = v2.questions().get(1);
    assertThat(v2Q2.position()).isEqualTo(2);
    assertThat(v2Q2.reviewStatus()).isEqualTo(ReviewStatus.DISCARDED);
  }

  @Test
  @DisplayName("Invariantes del constructor rechazan configuraciones inválidas")
  void constructorInvariants() {
    ReviewedQuestion q = GeneratorFixtures.reviewedQuestion(1, ReviewStatus.PENDING, source);

    assertThatThrownBy(
            () ->
                new ReviewDraft(
                    UUID.randomUUID(), requestId, cohortId, 0, DraftStatus.IN_REVIEW,
                    null, teacherId, ModelUsage.none("v1"), List.of(q), null, null, Instant.now()))
        .isInstanceOf(IllegalArgumentException.class);

    assertThatThrownBy(
            () ->
                new ReviewDraft(
                    UUID.randomUUID(), requestId, cohortId, 1, DraftStatus.APPROVED,
                    null, teacherId, ModelUsage.none("v1"), List.of(q), teacherId, null, Instant.now()))
        .isInstanceOf(IllegalArgumentException.class);

    assertThatThrownBy(
            () ->
                new ReviewDraft(
                    UUID.randomUUID(), requestId, cohortId, 1, DraftStatus.IN_REVIEW,
                    null, teacherId, ModelUsage.none("v1"), List.of(q), teacherId, Instant.now(), Instant.now()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("recordFailedRegeneration y contadores de revisión")
  void recordFailedRegenerationAndCounters() {
    ReviewedQuestion q1 = GeneratorFixtures.reviewedQuestion(1, ReviewStatus.PENDING, source);
    ReviewedQuestion q2 = GeneratorFixtures.reviewedQuestion(2, ReviewStatus.DISCARDED, source);
    ReviewDraft draft =
        GeneratorFixtures.reviewDraft(requestId, cohortId, teacherId, List.of(q1, q2));

    assertThat(draft.discardedCount()).isEqualTo(1);
    assertThat(draft.pendingCount()).isEqualTo(1);

    ReviewDraft afterFail =
        draft.recordFailedRegeneration(q1.id(), List.of("Timeout del modelo"));
    ReviewedQuestion updatedQ1 = afterFail.question(q1.id());
    assertThat(updatedQ1.regenerationsUsed()).isEqualTo(1);
    assertThat(updatedQ1.failureReasons()).containsExactly("Timeout del modelo");

    // Buscar pregunta inexistente lanza excepción
    UUID unknown = UUID.randomUUID();
    assertThatThrownBy(() -> draft.question(unknown))
        .isInstanceOf(java.util.NoSuchElementException.class);

    // Intentar abrir siguiente versión desde un borrador IN_REVIEW lanza excepción
    assertThatThrownBy(() -> draft.createNextVersion(UUID.randomUUID(), teacherId, Instant.now()))
        .isInstanceOf(IllegalStateException.class);
  }
}
