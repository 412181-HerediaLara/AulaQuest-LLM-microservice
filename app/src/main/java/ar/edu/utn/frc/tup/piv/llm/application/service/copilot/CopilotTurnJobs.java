package ar.edu.utn.frc.tup.piv.llm.application.service.copilot;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.EvaluatorAuthoringService;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn.CopilotTurnTask;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotSession;
import java.util.Map;
import java.util.UUID;

/**
 * Encola el trabajo {@code COPILOT_TURN} de un turno que ya está guardado.
 * El orden importa: si el trabajo se encolara antes que el turno, el worker
 * podría tomarlo sin encontrar el turno y cerrarlo como omitido, y el turno
 * quedaría en vuelo para siempre.
 */
public final class CopilotTurnJobs {

  /** Sesiones y turnos. */
  private final CopilotSessionStore store;
  /** Cola de autoría. */
  private final EvaluatorAuthoringService queue;

  /**
   * @param storeParam sesiones y turnos
   * @param queueParam cola de autoría
   */
  public CopilotTurnJobs(CopilotSessionStore storeParam, EvaluatorAuthoringService queueParam) {
    this.store = storeParam;
    this.queue = queueParam;
  }

  /**
   * Encola el trabajo de un turno ya guardado; si falla, lo pasa a FAILED.
   * @param session sesión del turno
   * @param turnId turno ya guardado
   * @param jobKey clave de idempotencia
   * @param actor quien lo pide
   * @return id del trabajo asociado
   */
  public UUID enqueue(CopilotSession session, UUID turnId, UUID jobKey, CallerIdentity actor) {
    try {
      var job = queue.submit(new EvaluatorAuthoringService.Submission(session.courseCohortId(),
          AuthoringJobKind.COPILOT_TURN, payload(session, turnId), jobKey, AiCallDomain.CALIBRATION_COPILOT), actor);
      store.attachJob(turnId, job.id());
      return job.id();
    } catch (RuntimeException e) {
      store.markFailed(turnId, CopilotTurnTask.PROVIDER_UNAVAILABLE);
      throw e;
    }
  }

  private static Map<String, String> payload(CopilotSession session, UUID turnId) {
    return Map.of("session_id", session.id().toString(), "turn_id", turnId.toString());
  }
}
