package ar.edu.utn.frc.tup.piv.llm.application.service.copilot;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.EvaluatorAuthoringService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotAuthor;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotSession;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotStage;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurn;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurnKind;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurnStatus;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Apertura de etapa del copiloto: al crear una sesión o avanzar de etapa,
 * encola un turno {@code STAGE_CHANGE} en {@code PENDING} sin texto del docente.
 * Al volver atrás, ir a una etapa terminal o con el límite alcanzado, deja el
 * cambio en {@code SUCCEEDED} sin llamar al modelo.
 */
final class CopilotStageOpening {

  /** Sesiones y turnos. */
  private final CopilotSessionStore store;
  /** Cola de autoría: encola los trabajos {@code COPILOT_TURN}. */
  private final EvaluatorAuthoringService queue;

  CopilotStageOpening(CopilotSessionStore storeParam, EvaluatorAuthoringService queueParam) {
    this.store = storeParam;
    this.queue = queueParam;
  }

  /**
   * Decide si el movimiento abre la etapa con turno del copiloto.
   *
   * @param session sesión actual
   * @param target etapa destino
   * @return {@code true} si avanza a una etapa no terminal y hay cupo
   */
  boolean opens(CopilotSession session, CopilotStage target) {
    return target.ordinal() > session.stage().ordinal() && !target.isTerminal()
        && !CopilotPolicy.messageLimitReached(session.turnCount());
  }

  /**
   * Construye el turno del cambio de etapa: apertura encolada o cambio cerrado.
   * @param session sesión actual
   * @param actor docente que pide el cambio
   * @param opening si abre la etapa con el modelo
   * @param now instante actual
   * @return turno listo para persistir
   */
  CopilotTurn turnFor(CopilotSession session, CallerIdentity actor, boolean opening, Instant now) {
    if (opening) {
      return openingTurn(session, actor, now);
    }
    return new CopilotTurn(UUID.randomUUID(), session.id(), session.organizationId(),
        session.courseCohortId(), 0, CopilotAuthor.TEACHER, CopilotTurnKind.STAGE_CHANGE, null, null, null, null,
        CopilotTurnStatus.SUCCEEDED, null, null, null, null, null, null, now, now);
  }

  /**
   * Guarda la apertura de SCOPE de una sesión recién creada.
   *
   * @param session sesión recién creada
   * @param actor docente
   * @param now instante actual
   * @return la sesión actualizada, o la original si la escritura no aplicó
   */
  CopilotSession openInitial(CopilotSession session, CallerIdentity actor, Instant now) {
    CopilotTurn opening = openingTurn(session, actor, now);
    var outcome = store.applyTurnResult(new CopilotSessionStore.ApplyTurnResult(session.organizationId(),
        session.courseCohortId(), session.id(), session.revision(), null, opening, session.bundleDraft(),
        session.draftMeta(), null, now));
    return outcome instanceof CopilotSessionStore.ApplyOutcome.Applied applied ? applied.session() : session;
  }

  private CopilotTurn openingTurn(CopilotSession session, CallerIdentity actor, Instant now) {
    UUID turnId = UUID.randomUUID();
    Map<String, String> payload = Map.of("session_id", session.id().toString(), "turn_id", turnId.toString());
    var job = queue.submit(new EvaluatorAuthoringService.Submission(session.courseCohortId(),
        AuthoringJobKind.COPILOT_TURN, payload, turnId, AiCallDomain.CALIBRATION_COPILOT), actor);
    return new CopilotTurn(turnId, session.id(), session.organizationId(), session.courseCohortId(), 0,
        CopilotAuthor.COPILOT, CopilotTurnKind.STAGE_CHANGE, null, null, null, null, CopilotTurnStatus.PENDING,
        null, null, null, null, job.id(), null, now, now);
  }
}
