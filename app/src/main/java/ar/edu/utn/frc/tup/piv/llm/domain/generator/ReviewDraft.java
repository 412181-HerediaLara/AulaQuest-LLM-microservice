package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

// Agregado de dominio que representa una versión del borrador en revisión.
public record ReviewDraft(
    UUID id,
    UUID generationRequestId,
    UUID courseCohortId,
    int version,
    DraftStatus status,
    Integer basedOnVersion,
    UUID createdBy,
    ModelUsage usage,
    List<ReviewedQuestion> questions,
    UUID approvedBy,
    Instant approvedAt,
    Instant createdAt) {

  /** Versión mínima válida de un borrador. */
  private static final int MIN_VERSION = 1;

  /**
   * Validación defensiva de invariantes del borrador.
   */
  public ReviewDraft {
    Objects.requireNonNull(id, "El id no puede ser nulo");
    Objects.requireNonNull(generationRequestId, "El pedido no puede ser nulo");
    Objects.requireNonNull(courseCohortId, "La cohorte no puede ser nula");
    Objects.requireNonNull(status, "El estado no puede ser nulo");
    Objects.requireNonNull(createdBy, "El creador no puede ser nulo");
    Objects.requireNonNull(createdAt, "La fecha no puede ser nula");
    if (version < MIN_VERSION) {
      throw new IllegalArgumentException("La versión debe ser >= 1: " + version);
    }
    if (status == DraftStatus.APPROVED && approvedAt == null) {
      throw new IllegalArgumentException("APPROVED requiere approvedAt");
    }
    if (status == DraftStatus.IN_REVIEW && approvedAt != null) {
      throw new IllegalArgumentException("IN_REVIEW no admite approvedAt");
    }
    questions = copyOrEmpty(questions);
  }

  private static List<ReviewedQuestion> copyOrEmpty(List<ReviewedQuestion> list) {
    return list == null ? List.of() : List.copyOf(list);
  }

  /**
   * Crea una versión 1 inicial para un pedido de generación.
   *
   * @return borrador versión 1 en estado IN_REVIEW
   */
  public static ReviewDraft initial(
      UUID id,
      UUID reqId,
      UUID cohortId,
      UUID creatorId,
      ModelUsage usage,
      List<ReviewedQuestion> questions,
      Instant now) {
    return new ReviewDraft(
        id,
        reqId,
        cohortId,
        MIN_VERSION,
        DraftStatus.IN_REVIEW,
        null,
        creatorId,
        usage,
        questions,
        null,
        null,
        now);
  }

  /**
   * Cantidad de preguntas pendientes de dictamen.
   *
   * @return preguntas en estado PENDING
   */
  public int pendingCount() {
    return (int)
        questions.stream()
            .filter(q -> q.reviewStatus() == ReviewStatus.PENDING)
            .count();
  }

  /**
   * Cantidad de preguntas aprobadas.
   *
   * @return preguntas en estado APPROVED
   */
  public int approvedCount() {
    return (int)
        questions.stream()
            .filter(q -> q.reviewStatus() == ReviewStatus.APPROVED)
            .count();
  }

  /**
   * Cantidad de preguntas descartadas.
   *
   * @return preguntas en estado DISCARDED
   */
  public int discardedCount() {
    return (int)
        questions.stream()
            .filter(q -> q.reviewStatus() == ReviewStatus.DISCARDED)
            .count();
  }

  /**
   * Busca una pregunta por su identificador.
   *
   * @param questionId identificador de la pregunta
   * @return la pregunta encontrada
   */
  public ReviewedQuestion question(UUID questionId) {
    return questions.stream()
        .filter(q -> q.id().equals(questionId))
        .findFirst()
        .orElseThrow(
            () -> new NoSuchElementException("No existe la pregunta: " + questionId));
  }

  /**
   * Valida que el borrador se encuentre en estado editable (IN_REVIEW).
   */
  public void ensureEditable() {
    if (status == DraftStatus.APPROVED) {
      throw new DraftNotEditableException(
          "La versión " + version + " del borrador ya fue aprobada y es inmutable");
    }
  }

  /**
   * Actualiza el dictamen de revisión de una pregunta individual.
   *
   * @param questionId identificador de la pregunta
   * @param newStatus nuevo estado de revisión
   * @return nuevo ReviewDraft con la pregunta actualizada
   */
  public ReviewDraft reviewQuestion(UUID questionId, ReviewStatus newStatus) {
    ensureEditable();
    ReviewedQuestion current = question(questionId);
    ReviewedQuestion updated = current.withStatus(newStatus);
    return withUpdatedQuestion(updated);
  }

  /**
   * Aplica una edición manual al contenido de una pregunta.
   * La pregunta vuelve automáticamente a estado PENDING (D13).
   *
   * @param questionId identificador de la pregunta
   * @param edit nuevo enunciado y respuesta
   * @return nuevo ReviewDraft con la pregunta editada
   */
  public ReviewDraft editQuestion(UUID questionId, QuestionEdit edit) {
    ensureEditable();
    ReviewedQuestion current = question(questionId);
    ReviewedQuestion updated = current.withEdit(edit);
    return withUpdatedQuestion(updated);
  }

  /**
   * Registra una regeneración exitosa de una pregunta por parte del modelo.
   *
   * @param questionId identificador de la pregunta
   * @param newQuestion nueva pregunta generada
   * @return nuevo ReviewDraft con la pregunta regenerada
   */
  public ReviewDraft regenerateQuestion(
      UUID questionId, GeneratedQuestion newQuestion) {
    ensureEditable();
    ReviewedQuestion current = question(questionId);
    RegenerationLimit limit =
        RegenerationLimit.of(current.regenerationsUsed()).increment();
    ReviewedQuestion updated =
        current.withRegeneration(newQuestion, limit.used());
    return withUpdatedQuestion(updated);
  }

  /**
   * Registra un fallo en la regeneración (D7: consume intento, preserva contenido).
   *
   * @param questionId identificador de la pregunta
   * @param reasons motivos de rechazo del intento fallido
   * @return nuevo ReviewDraft con el contador incrementado y motivos registrados
   */
  public ReviewDraft recordFailedRegeneration(
      UUID questionId, List<String> reasons) {
    ensureEditable();
    ReviewedQuestion current = question(questionId);
    RegenerationLimit limit =
        RegenerationLimit.of(current.regenerationsUsed()).increment();
    ReviewedQuestion updated =
        current.withFailedRegeneration(reasons, limit.used());
    return withUpdatedQuestion(updated);
  }

  /**
   * Aprueba el conjunto de preguntas del borrador (D9, D10, D11).
   *
   * @return nuevo ReviewDraft en estado APPROVED
   */
  public ReviewDraft approve(
      UUID actorId,
      Instant approvalInstant,
      Set<UUID> activeDocs,
      boolean ackRetired) {
    ensureEditable();
    Objects.requireNonNull(actorId, "El actor no puede ser nulo");
    Objects.requireNonNull(approvalInstant, "La fecha no puede ser nula");

    List<UUID> pendingIds =
        questions.stream()
            .filter(q -> q.reviewStatus() == ReviewStatus.PENDING)
            .map(ReviewedQuestion::id)
            .toList();
    if (!pendingIds.isEmpty()) {
      throw new PendingQuestionsException(pendingIds);
    }

    if (approvedCount() == 0) {
      throw new IllegalStateException("Debe haber al menos una pregunta aprobada");
    }

    if (activeDocs != null) {
      List<UUID> affectedIds =
          questions.stream()
              .filter(q -> q.reviewStatus() == ReviewStatus.APPROVED)
              .filter(q -> !activeDocs.contains(q.source().documentId()))
              .map(ReviewedQuestion::id)
              .toList();
      if (!affectedIds.isEmpty() && !ackRetired) {
        throw new RetiredSourcesException(affectedIds);
      }
    }

    return new ReviewDraft(
        id,
        generationRequestId,
        courseCohortId,
        version,
        DraftStatus.APPROVED,
        basedOnVersion,
        createdBy,
        usage,
        questions,
        actorId,
        approvalInstant,
        createdAt);
  }

  /**
   * Crea una nueva versión en revisión a partir de esta versión aprobada.
   *
   * @param newDraftId identificador para el nuevo borrador
   * @param actorId docente que abre la nueva versión
   * @param now fecha de creación de la nueva versión
   * @return nueva versión en estado IN_REVIEW
   */
  public ReviewDraft createNextVersion(
      UUID newDraftId, UUID actorId, Instant now) {
    if (status != DraftStatus.APPROVED) {
      throw new IllegalStateException(
          "Solo se abre versión a partir de una aprobada");
    }
    List<ReviewedQuestion> copiedQuestions =
        questions.stream()
            .map(
                q ->
                    new ReviewedQuestion(
                        UUID.randomUUID(),
                        q.position(),
                        q.type(),
                        q.difficulty(),
                        q.statement(),
                        q.answer(),
                        q.reviewStatus(),
                        q.edited(),
                        q.regenerationsUsed(),
                        q.failureReasons(),
                        q.source()))
            .toList();

    return new ReviewDraft(
        newDraftId,
        generationRequestId,
        courseCohortId,
        version + 1,
        DraftStatus.IN_REVIEW,
        version,
        actorId,
        usage,
        copiedQuestions,
        null,
        null,
        now);
  }

  private ReviewDraft withUpdatedQuestion(ReviewedQuestion updated) {
    List<ReviewedQuestion> updatedList = new ArrayList<>(questions.size());
    for (ReviewedQuestion q : questions) {
      if (q.id().equals(updated.id())) {
        updatedList.add(updated);
      } else {
        updatedList.add(q);
      }
    }
    return new ReviewDraft(
        id,
        generationRequestId,
        courseCohortId,
        version,
        status,
        basedOnVersion,
        createdBy,
        usage,
        updatedList,
        approvedBy,
        approvedAt,
        createdAt);
  }
}
