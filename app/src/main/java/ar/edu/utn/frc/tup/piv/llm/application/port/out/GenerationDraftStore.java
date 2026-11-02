package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ReviewDraft;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ReviewedQuestion;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.TypeDistribution;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Persistencia para borradores, preguntas y eventos de revisión.
 */
public interface GenerationDraftStore {

  // Datos de aprobación del borrador docente.
  record DraftApproval(
      UUID approvedBy,
      Instant approvedAt,
      int approvedCount,
      int discardedCount) { }

  /**
   * Guarda de forma idempotente la versión 1 de un borrador con sus preguntas.
   * Si ya existe un borrador para el pedido, devuelve el borrador existente.
   *
   * @param draft borrador versión 1 a guardar
   * @return el borrador guardado o existente
   */
  ReviewDraft saveInitialDraftIfAbsent(ReviewDraft draft);

  /**
   * Busca la versión más reciente del borrador para un pedido.
   *
   * @param courseCohortId curso-cohorte
   * @param generationRequestId pedido de generación
   * @return borrador con sus preguntas, o vacío si no existe
   */
  Optional<ReviewDraft> findLatest(UUID courseCohortId, UUID generationRequestId);

  /**
   * Busca una versión específica del borrador para un pedido.
   *
   * @param courseCohortId curso-cohorte
   * @param generationRequestId pedido de generación
   * @param version número de versión
   * @return borrador con sus preguntas, o vacío si no existe
   */
  Optional<ReviewDraft> findByVersion(UUID courseCohortId, UUID generationRequestId, int version);

  /**
   * Bloquea la fila del borrador con FOR UPDATE y carga sus preguntas.
   *
   * @param courseCohortId curso-cohorte
   * @param draftId identificador del borrador
   * @return borrador bloqueado, o vacío si no existe
   */
  Optional<ReviewDraft> lockForUpdate(UUID courseCohortId, UUID draftId);

  /**
   * Bloquea la versión más reciente del borrador con FOR UPDATE.
   *
   * @param courseCohortId curso-cohorte
   * @param generationRequestId identificador del pedido
   * @return borrador bloqueado, o vacío si no existe
   */
  Optional<ReviewDraft> lockLatestForUpdate(UUID courseCohortId, UUID generationRequestId);

  /**
   * Actualiza enunciado, respuesta, estado, regeneraciones y motivos.
   *
   * @param courseCohortId curso-cohorte
   * @param draftId identificador del borrador
   * @param question pregunta con datos actualizados
   * @return true si la fila fue actualizada, false si no se encontró
   */
  boolean updateQuestion(UUID courseCohortId, UUID draftId, ReviewedQuestion question);

  /**
   * Marca el borrador como aprobado registrando docente y totales.
   *
   * @param courseCohortId curso-cohorte
   * @param draftId identificador del borrador
   * @param approval datos de la aprobación
   * @return true si se actualizó, false si no se encontró
   */
  boolean markApproved(UUID courseCohortId, UUID draftId, DraftApproval approval);

  /**
   * Inserta una nueva versión del borrador copiando las preguntas persistidas.
   *
   * @param nextVersionDraft nuevo borrador en estado IN_REVIEW con sus preguntas
   * @return el borrador insertado
   */
  ReviewDraft createNextVersion(ReviewDraft nextVersionDraft);

  /**
   * Registra un evento de auditoría en generation_review_events.
   *
   * @param event evento de revisión a persistir
   */
  void recordReviewEvent(ReviewEvent event);

  /**
   * Estado del pedido de generación que es dueño del borrador.
   *
   * @param courseCohortId curso-cohorte
   * @param generationRequestId pedido de generación
   * @return estado del pedido, o vacío si no existe en ese curso-cohorte
   */
  Optional<GenerationStatus> requestStatus(UUID courseCohortId, UUID generationRequestId);

  /**
   * Tema de foco e indicaciones del pedido original, para regenerar una
   * pregunta con el contexto que el docente dio al pedirla.
   *
   * @param courseCohortId curso-cohorte
   * @param generationRequestId pedido de generación
   * @return el contexto del pedido, o vacío si no existe en ese curso-cohorte
   */
  Optional<RegenerationContext> regenerationContext(UUID courseCohortId, UUID generationRequestId);

  /**
   * Contexto opcional del pedido que la regeneración conserva.
   *
   * @param focusTopic tema de foco, o {@code null}
   * @param instructions indicaciones libres, o {@code null}
   * @param distribution distribución del pedido; vacía si se pidió por porcentajes
   */
  record RegenerationContext(
      String focusTopic, String instructions, List<TypeDistribution> distribution) {

    /**
     * Contexto de un pedido por porcentajes.
     *
     * @param focusTopicParam tema de foco, o {@code null}
     * @param instructionsParam indicaciones libres, o {@code null}
     */
    public RegenerationContext(String focusTopicParam, String instructionsParam) {
      this(focusTopicParam, instructionsParam, List.of());
    }
  }
}
