package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.EvaluatorAuthoringService;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotTurnJobs;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotAuthor;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotSession;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurn;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurnKind;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurnStatus;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Encola el trabajo {@code COPILOT_TURN} y guarda el turno de casos en
 * PENDING (o lo reencola si falló).
 */
final class CopilotTurnEnqueuer {

  /** Cola de autoría: encola los trabajos {@code COPILOT_TURN}. */
  private final EvaluatorAuthoringService queue;
  /** Sesiones y turnos. */
  private final CopilotSessionStore store;
  /** Encola el trabajo de un turno ya guardado. */
  private final CopilotTurnJobs jobs;
  /** Reloj del sistema. */
  private final Clock clock;

  // Lo que se guarda del turno que se encola.
  /**
   * @param kind tipo de turno
   * @param author quién lo pide
   * @param patch operaciones del turno, o nulo
   * @param focus ruta del caso a ensayar, o nulo
   * @param phase fase inicial
   * @param total casos a recorrer
   */
  record TurnDraft(CopilotTurnKind kind, CopilotAuthor author, JsonNode patch, String focus, String phase,
      int total) {
  }

  CopilotTurnEnqueuer(EvaluatorAuthoringService queueParam, CopilotSessionStore storeParam, Clock clockParam) {
    this.queue = queueParam;
    this.store = storeParam;
    this.clock = clockParam;
    this.jobs = new CopilotTurnJobs(storeParam, queueParam);
  }

  // Clave determinista por sesión y clave de idempotencia: es el id del turno y
  // la clave del trabajo del primer intento.
  static UUID turnIdOf(CopilotSession session, UUID idempotencyKey) {
    return UUID.nameUUIDFromBytes((session.id() + ":" + idempotencyKey).getBytes(StandardCharsets.UTF_8));
  }

  // Encola el trabajo y guarda el turno en PENDING. El id del turno y la clave
  // del trabajo son la misma para el primer intento, así que un reintento con
  // la misma clave llega a este mismo turno.
  CopilotTurn enqueue(CopilotSession session, UUID turnId, TurnDraft draft, UUID idempotencyKey,
      CallerIdentity actor) {
    Instant now = clock.instant();
    var insert = store.addTeacherTurn(session.organizationId(), session.courseCohortId(), session.id(),
        new CopilotTurn(turnId, session.id(), session.organizationId(), session.courseCohortId(), 0, draft.author(),
            draft.kind(), null, draft.patch(), null, draft.focus(), CopilotTurnStatus.PENDING, null, draft.phase(),
            JsonNodeFactory.instance.objectNode().put("current", 0).put("total", draft.total()), null, null,
            idempotencyKey == null ? null : idempotencyKey.toString(), now, now));
    var stored = insert.orElseThrow(() -> new CopilotCaseException(CopilotCaseService.SESSION_NOT_FOUND,
        "La sesión no es de ese curso"));
    if (stored.created()) {
      // El turno ya está guardado: el worker lo encuentra.
      return stored.turn().withJobId(jobs.enqueue(session, turnId, turnId, actor));
    }
    return stored.turn();
  }

  // Un turno fallido vuelve a la cola con un trabajo nuevo: la clave del
  // trabajo incluye el trabajo anterior.
  void requeue(CopilotSession session, CopilotTurn failed, CallerIdentity actor) {
    String previousJob = String.valueOf(failed.jobId());
    UUID jobKey = UUID.nameUUIDFromBytes((failed.id() + ":" + previousJob).getBytes(StandardCharsets.UTF_8));
    var job = queue.submit(new EvaluatorAuthoringService.Submission(session.courseCohortId(),
        AuthoringJobKind.COPILOT_TURN, payload(session, failed.id()), jobKey, AiCallDomain.CALIBRATION_COPILOT),
        actor);
    store.requeueFailedTurn(session.organizationId(), session.courseCohortId(), session.id(), failed.id(), job.id());
  }

  // Entrada del trabajo: la misma forma que lee CopilotTurnTask.
  private static Map<String, String> payload(CopilotSession session, UUID turnId) {
    return Map.of("session_id", session.id().toString(), "turn_id", turnId.toString());
  }
}
