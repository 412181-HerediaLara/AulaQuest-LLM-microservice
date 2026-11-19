package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookTurnPort;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Cancelar una pregunta del cuaderno. El turno se identifica por la
 * Idempotency-Key con la que el alumno la mandó. El chat revisa el estado
 * antes de clasificar la intención, antes de cada llamada al modelo y justo
 * antes de guardar: una pregunta cancelada antes del modelo no se llama ni se
 * cobra, y una cancelada mientras genera descarta la respuesta (lo que el
 * proveedor ya gastó se liquida como siempre). */
@Service
public class NotebookTurnService {
  /** Estado de las preguntas. */
  private final NotebookTurnPort turns;

  /** @param turnsParam estado de las preguntas */
  public NotebookTurnService(NotebookTurnPort turnsParam) {
    this.turns = turnsParam;
  }

  /** Registra que la pregunta empieza.
   * @param courseCohortId curso
   * @param student alumno
   * @param key Idempotency-Key del turno
   * @throws CodedException 409 {@code LLM_NOTEBOOK_TURN_CANCELLED} si se canceló */
  public void begin(UUID courseCohortId, CallerIdentity student, UUID key) {
    if (turns.begin(courseCohortId, student.delegatedUserId(), key) == NotebookTurnPort.Status.CANCELLED) {
      throw cancelled();
    }
  }

  /** Corta el turno si el alumno lo canceló.
   * @param courseCohortId curso
   * @param learnerId alumno
   * @param key Idempotency-Key del turno
   * @throws CodedException 409 {@code LLM_NOTEBOOK_TURN_CANCELLED} si se canceló */
  public void checkpoint(UUID courseCohortId, UUID learnerId, UUID key) {
    if (turns.isCancelled(courseCohortId, learnerId, key)) {
      throw cancelled();
    }
  }

  /** @param courseCohortId curso
   * @param learnerId alumno
   * @param key Idempotency-Key del turno
   * @return {@code false} si el alumno la canceló antes: no hay que guardarla */
  public boolean complete(UUID courseCohortId, UUID learnerId, UUID key) {
    return turns.complete(courseCohortId, learnerId, key);
  }

  /** Cancela la pregunta; repetirlo no cambia nada.
   * @param courseCohortId curso
   * @param student alumno
   * @param key Idempotency-Key del turno
   * @throws CodedException 409 {@code LLM_NOTEBOOK_TURN_ALREADY_COMPLETED} */
  public void cancel(UUID courseCohortId, CallerIdentity student, UUID key) {
    if (turns.cancel(courseCohortId, student.delegatedUserId(), key) == NotebookTurnPort.Status.DONE) {
      throw new CodedException(CatalogCodes.LLM_NOTEBOOK_TURN_ALREADY_COMPLETED, "La pregunta ya terminó");
    }
  }

  /** Toma la pregunta: un segundo pedido con la misma clave mientras se
   * responde corta con 409 en lugar de responder dos veces.
   * @param courseCohortId curso
   * @param learnerId alumno
   * @param key Idempotency-Key del turno
   * @param lease plazo de la toma */
  public void claim(UUID courseCohortId, UUID learnerId, UUID key, java.time.Duration lease) {
    if (!turns.claim(courseCohortId, learnerId, key, lease)) {
      throw new CodedException(CatalogCodes.LLM_NOTEBOOK_TURN_IN_PROGRESS,
          "Esta pregunta ya se está respondiendo", java.util.Map.of("key", key.toString()));
    }
  }

  /** @param courseCohortId curso
   * @param learnerId alumno
   * @param key Idempotency-Key del turno que falló */
  public void release(UUID courseCohortId, UUID learnerId, UUID key) {
    turns.release(courseCohortId, learnerId, key);
  }

  private static CodedException cancelled() {
    return new CodedException(CatalogCodes.LLM_NOTEBOOK_TURN_CANCELLED, "La pregunta se canceló");
  }
}
