package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AttemptEvaluationLookupPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.EvaluationOutcome;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluationEngine;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Decide si un intento cerrado todavía se puede evaluar. Un intento queda
 * resuelto una sola vez, con nota o sin ella: un aviso repetido no publica
 * nada de nuevo. Sin evidencia (chat vacío o solo preguntas sin ayuda) lo
 * cierra con `SCORE_NOT_EVALUATED`, sin llamar al modelo. */
@SuppressWarnings("PMD.CommentSize")
final class AttemptEvidenceGate {
  /** Logger de los cierres sin nota. */
  private static final Logger LOG = LoggerFactory.getLogger(AttemptEvidenceGate.class);

  /** Evaluaciones ya publicadas, append-only. */
  private final AttemptEvaluationLookupPort published;
  /** Publica el resultado y cierra la fila diferida del intento. */
  private final EvaluationOutcomeRecorder outcomes;

  /** @param publishedParam evaluaciones publicadas
   * @param outcomesParam publicación del resultado y cola diferida */
  AttemptEvidenceGate(
      AttemptEvaluationLookupPort publishedParam, EvaluationOutcomeRecorder outcomesParam) {
    this.published = publishedParam;
    this.outcomes = outcomesParam;
  }

  /** Qué hacer con un intento.
   * @param usable turnos que van al modelo; solo si {@code closedAs} es nulo
   * @param closedAs resultado con que ya quedó cerrado, o {@code null} */
  record Admission(JsonNode usable, EvaluationOutcome closedAs) {
    /** @return how the student used the assistant in the usable turns (level, code blocks returned, tool calls,
     *     kept edits and time span); socratic-only when there are none */
    AssistedTranscriptProfile profile() {
      return AssistedTranscriptProfile.of(usable);
    }

    /** @return si el intento ya quedó resuelto y no hay que evaluarlo */
    boolean closed() {
      return closedAs != null;
    }
  }

  /** Como {@link #resolve(ClosedAttempt)}, salvo que el curso sea sin IA: con
   * el mismo candado, y si no estaba resuelto, lo cierra sin publicar nada ni
   * mirar su evidencia.
   * @param attempt intento cerrado que se quiere evaluar
   * @param engine motor elegido en esta pasada
   * @return los turnos a evaluar, o con qué resultado ya quedó cerrado */
  Admission resolve(ClosedAttempt attempt, EvaluationEngine engine) {
    if (engine != EvaluationEngine.NONE) {
      return resolve(attempt);
    }
    published.lockAttempt(attempt.attemptId());
    Admission duplicate = duplicateOf(attempt.attemptId());
    return duplicate != null
        ? duplicate
        : new Admission(null, outcomes.skipWithoutAi(attempt, Runnable::run));
  }

  /** Resuelve el intento y deja asentado el resultado: escribe, porque publica
   * el evento sin nota o cierra la fila diferida de un duplicado. El candado
   * por intento dura hasta el commit de esta fase corta: la llamada al modelo
   * va después, fuera de ella, y la protege el lease del claim.
   * @param attempt intento cerrado que se quiere evaluar
   * @return los turnos a evaluar, o con qué resultado ya quedó cerrado */
  Admission resolve(ClosedAttempt attempt) {
    var attemptId = attempt.attemptId();
    // Sin el candado, el listener (cierre reenviado) y el worker (fila
    // diferida)
    // podrían resolver el mismo intento a la vez y publicar dos resultados.
    published.lockAttempt(attemptId);
    Admission duplicate = duplicateOf(attemptId);
    if (duplicate != null) {
      return duplicate;
    }
    var selection = EvaluableTranscript.select(attempt.transcript());
    if (selection.evaluable()) {
      return new Admission(selection.usable(), null);
    }
    LOG.info("Intento {} sin evidencia evaluable [reason={}]", attemptId, selection.reason());
    outcomes.recordNotEvaluated(attempt, selection.reason());
    return new Admission(null, EvaluationOutcome.NOT_EVALUATED);
  }

  // Un intento ya resuelto, con nota o sin ella, no se vuelve a resolver: se
  // cierra su fila diferida y no cuenta como una pasada nueva. Exige el
  // candado.
  private Admission duplicateOf(UUID attemptId) {
    if (published.alreadyEvaluated(attemptId)) {
      LOG.warn("Intento {} ya está puntuado, suprimiendo evento duplicado", attemptId);
      outcomes.recordAlreadyScored(attemptId);
      return new Admission(null, EvaluationOutcome.COMPLETED);
    }
    if (outcomes.notEvaluatedAlreadyPublished(attemptId)) {
      LOG.warn("Intento {} ya cerró sin nota, suprimiendo evento duplicado", attemptId);
      outcomes.recordAlreadyNotEvaluated(attemptId);
      return new Admission(null, EvaluationOutcome.COMPLETED);
    }
    return null;
  }
}
