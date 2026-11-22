package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotSession;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotStage;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurn;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Sesiones y turnos del copiloto de calibración. Toda lectura y escritura se
 * acota a la organización y al curso que se pasan: una sesión ajena no se ve.
 * Las escrituras que cambian la sesión cuentan con bloqueo optimista por {@code
 * revision}.
 */
public interface CopilotSessionStore {

  /**
   * Guarda una sesión nueva si el docente no tiene otra activa para ese curso y
   * desafío.
   *
   * @param session sesión nueva (revisión 0, etapa inicial)
   * @return la sesión creada, o la activa existente con {@code created = false}
   */
  Creation createOrGetActive(CopilotSession session);

  /**
   * @param organizationId organización
   * @param ownerUserId docente dueño
   * @param courseCohortId curso
   * @param challengeId desafío, o {@code null} para la sesión del curso
   * @return la sesión activa de ese docente para ese curso y desafío
   */
  Optional<CopilotSession> findActive(UUID organizationId, UUID ownerUserId, UUID courseCohortId, UUID challengeId);

  /**
   * @param organizationId organización
   * @param courseCohortId curso
   * @param sessionId sesión
   * @return la sesión, si es de esa organización y ese curso
   */
  Optional<CopilotSession> find(UUID organizationId, UUID courseCohortId, UUID sessionId);

  /**
   * Agrega un turno PENDING; si la clave de idempotencia existe, la devuelve.
   * @param organizationId organización de la sesión
   * @param courseCohortId curso de la sesión
   * @param sessionId sesión
   * @param turn turno nuevo; su número lo asigna la persistencia
   * @return turno, o vacío si la sesión no es de esa organización y curso
   */
  Optional<TurnInsert> addTeacherTurn(UUID organizationId, UUID courseCohortId, UUID sessionId, CopilotTurn turn);

  /**
   * @param organizationId organización
   * @param courseCohortId curso
   * @param sessionId sesión
   * @param turnId turno
   * @return el turno, si pertenece a esa sesión, organización y curso
   */
  Optional<CopilotTurn> findTurn(UUID organizationId, UUID courseCohortId, UUID sessionId, UUID turnId);

  /**
   * @param organizationId organización
   * @param courseCohortId curso
   * @param sessionId sesión
   * @param limit cuántos turnos como máximo
   * @return los últimos turnos, del más viejo al más nuevo
   */
  List<CopilotTurn> recentTurns(UUID organizationId, UUID courseCohortId, UUID sessionId, int limit);

  /**
   * Pasa el turno a RUNNING con fase y progreso; no hace nada si ya terminó.
   * @param turnId turno
   * @param phase fase (código), o {@code null}
   * @param progress {@code {current,total}}, o {@code null}
   * @return si el turno estaba en curso y se actualizó
   */
  boolean markRunning(UUID turnId, String phase, JsonNode progress);

  /**
   * Marca el turno como FAILED con su código de error. No hace nada si ya
   * terminó.
   *
   * @param turnId turno
   * @param errorCode código de error (COPILOT_*)
   * @return si el turno estaba en curso y se marcó
   */
  boolean markFailed(UUID turnId, String errorCode);

  /**
   * Asocia al turno el trabajo de la cola que lo va a correr. El turno se
   * guarda antes de encolar, así que nace sin trabajo.
   *
   * @param turnId turno
   * @param jobId trabajo de la cola
   * @return si el turno existe
   */
  boolean attachJob(UUID turnId, UUID jobId);

  /**
   * @param sessionId sesión
   * @return si la sesión tiene un turno PENDING o RUNNING
   */
  boolean hasInFlightTurn(UUID sessionId);

  // Re-encola un turno FAILED con la misma clave: pasa a PENDING, borra error,
  // fase y progreso y guarda el trabajo nuevo. Si no estaba FAILED, no cambia.
  // No suma revisión ni mensajes.
  /**
   * @param organizationId organización
   * @param courseCohortId curso
   * @param sessionId sesión
   * @param turnId turno fallido
   * @param jobId trabajo de la cola de este intento
   * @return si estaba FAILED y se re-encoló
   */
  boolean requeueFailedTurn(UUID organizationId, UUID courseCohortId, UUID sessionId, UUID turnId, UUID jobId);

  /**
   * Aplica un turno en una transacción: inserta el turno agregado y marca el
   * pedido como SUCCEEDED; guarda bundle, metadatos y etapa, y suma la revisión.
   * Si la revisión cambió, no aplica nada y devuelve RevisionConflict.
   * @param command lo que se aplica
   * @return sesión y turno, o el conflicto o la falta de sesión
   */
  ApplyOutcome applyTurnResult(ApplyTurnResult command);


  /**
   * Marca la sesión como ABANDONED; deja de ser la activa.
   * @param organizationId organización
   * @param courseCohortId curso
   * @param sessionId sesión
   * @return si había una sesión activa y se abandonó
   */
  boolean abandon(UUID organizationId, UUID courseCohortId, UUID sessionId);

  /**
   * Borra la sesión y sus turnos.
   *
   * @param organizationId organización
   * @param courseCohortId curso
   * @param sessionId sesión
   * @return si se borró
   */
  boolean delete(UUID organizationId, UUID courseCohortId, UUID sessionId);

  /**
   * Borra las sesiones vencidas (sus turnos caen por cascada).
   *
   * @param now instante de corte
   * @return cuántas sesiones se borraron
   */
  int purgeExpired(Instant now);

  /**
   * Resultado de crear una sesión.
   *
   * @param session sesión guardada o existente
   * @param created {@code true} si se creó ahora
   */
  record Creation(CopilotSession session, boolean created) {
  }

  /**
   * Resultado de agregar un turno del docente.
   *
   * @param turn turno guardado o existente
   * @param created {@code true} si se creó ahora; {@code false} si la clave de
   * idempotencia ya existía
   */
  record TurnInsert(CopilotTurn turn, boolean created) {
  }

  // Lo que se aplica a una sesión en una transacción; los nulos no cambian.
  // expectedRevision: revisión que vio quien aplica. requestTurnId: turno del
  // docente que pasa a SUCCEEDED. appended: turno que se agrega (su número lo
  // asigna la persistencia). now: instante del cambio (renueva el vencimiento).
  record ApplyTurnResult(
      UUID organizationId,
      UUID courseCohortId,
      UUID sessionId,
      long expectedRevision,
      UUID requestTurnId,
      CopilotTurn appended,
      JsonNode bundleDraft,
      JsonNode draftMeta,
      CopilotStage stage,
      Instant now) {
  }

  /** Resultado de aplicar un cambio a una sesión. */
  sealed interface ApplyOutcome {

    /**
     * Cambio aplicado.
     *
     * @param session sesión ya actualizada
     * @param turn turno agregado, o {@code null} si no se agregó ninguno
     */
    record Applied(CopilotSession session, CopilotTurn turn) implements ApplyOutcome {
    }

    /**
     * La revisión de la sesión cambió desde que el docente la vio. No se aplicó
     * nada.
     *
     * @param currentRevision revisión vigente
     */
    record RevisionConflict(long currentRevision) implements ApplyOutcome {
    }

    /** No hay sesión con esa organización y curso. */
    record NotFound() implements ApplyOutcome {
    }
  }
}
