package ar.edu.utn.frc.tup.piv.llm.application.service.copilot;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.EvaluatorAuthoringService;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotAuthor;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotSession;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotStage;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurn;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurnKind;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurnStatus;
import java.time.Instant;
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
  /** Encola el trabajo {@code COPILOT_TURN} de un turno ya guardado. */
  private final CopilotTurnJobs jobs;

  CopilotStageOpening(CopilotSessionStore storeParam, EvaluatorAuthoringService queueParam) {
    this.store = storeParam;
    this.jobs = new CopilotTurnJobs(storeParam, queueParam);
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
   * @param opening si abre la etapa con el modelo
   * @param now instante actual
   * @return turno listo para persistir
   */
  CopilotTurn turnFor(CopilotSession session, boolean opening, Instant now) {
    if (opening) {
      return openingTurn(session, now);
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
    CopilotTurn opening = openingTurn(session, now);
    var outcome = store.applyTurnResult(new CopilotSessionStore.ApplyTurnResult(session.organizationId(),
        session.courseCohortId(), session.id(), session.revision(), null, opening, session.bundleDraft(),
        session.draftMeta(), null, now));
    if (outcome instanceof CopilotSessionStore.ApplyOutcome.Applied applied) {
      enqueueIfOpening(applied.session(), opening, actor);
      return applied.session();
    }
    return session;
  }

  /**
   * Encola el trabajo de la apertura una vez que el turno está guardado. Un
   * cambio de etapa cerrado (sin modelo) no lleva trabajo.
   *
   * @param session sesión ya actualizada
   * @param change turno del cambio de etapa, ya guardado
   * @param actor docente
   */
  void enqueueIfOpening(CopilotSession session, CopilotTurn change, CallerIdentity actor) {
    if (change.status() == CopilotTurnStatus.PENDING) {
      jobs.enqueue(session, change.id(), change.id(), actor);
    }
  }

  private CopilotTurn openingTurn(CopilotSession session, Instant now) {
    UUID turnId = UUID.randomUUID();
    return new CopilotTurn(turnId, session.id(), session.organizationId(), session.courseCohortId(), 0,
        CopilotAuthor.COPILOT, CopilotTurnKind.STAGE_CHANGE, null, null, null, null, CopilotTurnStatus.PENDING,
        null, null, null, null, null, null, now, now);
  }
}
