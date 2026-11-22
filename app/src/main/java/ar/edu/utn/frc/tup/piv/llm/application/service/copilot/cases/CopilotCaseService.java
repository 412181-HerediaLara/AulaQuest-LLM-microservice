package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.EvaluatorAuthoringService;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases.CopilotTurnEnqueuer.TurnDraft;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn.CopilotDraftJson;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotAuthor;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotSession;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurn;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurnKind;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurnStatus;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Casos de uso de generación y ensayo de casos del copiloto (operaciones 8 y 9).
 * <p>Fachada: valida con {@link CopilotCaseRequestValidator}, arma el parche
 * con {@link CopilotCaseRequestPatch} y encola con
 * {@link CopilotTurnEnqueuer}.
 * <p>Ver docs/03-capacidades-de-ia/10-copiloto-authoring-operacion.md.
 */
public class CopilotCaseService {

  /**
   * Casos máximos por borrador: los mismos que admite una versión de golden
   * set.
   */
  public static final int MAX_CASES = CopilotCaseRequestValidator.MAX_CASES;
  /** Código del contrato: el pedido no cumple la forma o la etapa. */
  static final String VALIDATION = "COPILOT_VALIDATION";
  /**
   * Código del contrato: la revisión que mandó el docente ya no es la vigente.
   */
  static final String REVISION_CONFLICT = "COPILOT_REVISION_CONFLICT";
  /** Código del contrato: ya hay un turno en curso en la sesión. */
  static final String TURN_IN_PROGRESS = "COPILOT_TURN_IN_PROGRESS";
  /** Código del contrato: la sesión no existe o no es del docente. */
  static final String SESSION_NOT_FOUND = "COPILOT_SESSION_NOT_FOUND";
  /** Código del contrato: la sesión venció. */
  static final String SESSION_EXPIRED = "COPILOT_SESSION_EXPIRED";
  /** Nombre del origen del pedido automático, para el docente delegado. */
  private static final String AUTO_SERVICE = "copilot-turn";

  /** Sesiones y turnos. */
  private final CopilotSessionStore store;
  /** Serializador JSON. */
  private final ObjectMapper mapper;
  /** Reloj del sistema. */
  private final Clock clock;
  /** Encola los trabajos {@code COPILOT_TURN} y guarda los turnos. */
  private final CopilotTurnEnqueuer enqueuer;

  /**
   * @param storeParam sesiones y turnos
   * @param queueParam cola de autoría: encola los trabajos {@code
   *     COPILOT_TURN} y valida que el curso use IA
   * @param mapperParam serializador JSON
   * @param clockParam reloj del sistema
   */
  public CopilotCaseService(CopilotSessionStore storeParam, EvaluatorAuthoringService queueParam,
      ObjectMapper mapperParam, Clock clockParam) {
    this.store = storeParam;
    this.mapper = mapperParam;
    this.clock = clockParam;
    this.enqueuer = new CopilotTurnEnqueuer(queueParam, storeParam, clockParam);
  }

  // Pide la generación de casos (operación 8).
  /** @param session sesión leída por quien llama
   * @param revision revisión que vio el docente
   * @param targets un objetivo por caso, de 0 a 100 por dimensión
   * @param actor docente que lo pide
   * @param idempotencyKey clave de idempotencia (obligatoria)
   * @return el turno de casos */
  public CopilotTurn generate(CopilotSession session, long revision, List<Map<String, Integer>> targets,
      CallerIdentity actor, UUID idempotencyKey) {
    Optional<CopilotTurn> existing = existingTurn(session, idempotencyKey, actor);
    if (existing.isEmpty()) {
      JsonNode patch = CopilotCaseRequestPatch.build(mapper, targets);
      return existingOrNew(session, revision, idempotencyKey, actor, patch, targets);
    }
    if (existing.get().status() == CopilotTurnStatus.FAILED) {
      requireRetryable(session, revision, actor);
      List<Map<String, Integer>> missing = missingTargets(session, existing.get());
      if (!missing.isEmpty()) {
        CopilotCaseRequestValidator.validateCases(session, session.bundleDraft(), missing);
      }
      enqueuer.requeue(session, existing.get(), actor);
    }
    return replayed(session, existing.get().id());
  }

  // Pide el ensayo de un caso o de todos (operación 9).
  /** @param session sesión leída por quien llama
   * @param revision revisión que vio el docente
   * @param index caso a ensayar desde 0, o nulo para todos
   * @param actor docente que lo pide
   * @param idempotencyKey clave de idempotencia (obligatoria)
   * @return el turno de ensayo */
  public CopilotTurn rehearse(CopilotSession session, long revision, Integer index, CallerIdentity actor,
      UUID idempotencyKey) {
    Optional<CopilotTurn> existing = existingTurn(session, idempotencyKey, actor);
    if (existing.isEmpty()) {
      requireOpen(session, actor);
      requireRevision(session, revision);
      requireNoTurnInFlight(session);
      CopilotCaseRequestValidator.validateRehearsal(session, index);
      String focus = CopilotRehearsalPlan.focusOf(index);
      return enqueuer.enqueue(session, CopilotTurnEnqueuer.turnIdOf(session, idempotencyKey),
          new TurnDraft(CopilotTurnKind.REHEARSE, CopilotAuthor.TEACHER, null, focus,
              CopilotCaseRunner.PHASE_REHEARSING, rehearsalTotal(session, focus)), idempotencyKey, actor);
    }
    if (existing.get().status() == CopilotTurnStatus.FAILED) {
      requireRetryable(session, revision, actor);
      CopilotCaseRequestValidator.validateRehearsal(session, index);
      enqueuer.requeue(session, existing.get(), actor);
    }
    return replayed(session, existing.get().id());
  }

  /**
   * Indica si un pedido automático de casos se puede encolar con el borrador.
   * @param session sesión
   * @param bundle borrador que deja el turno de chat
   * @param targets pedidos de casos
   * @return {@code true} si la validación pasa
   */
  public boolean canQueueGeneration(CopilotSession session, JsonNode bundle, List<Map<String, Integer>> targets) {
    try {
      CopilotCaseRequestValidator.validateCases(session, bundle, targets);
      return true;
    } catch (CopilotCaseException rejected) {
      return false;
    }
  }

  /**
   * Encola los casos pedidos por el copiloto en un turno de chat (sin clave).
   * @param session sesión (etapa, dueño y curso)
   * @param bundle borrador ya aplicado por el turno de chat
   * @param targets pedidos de casos
   * @return el turno encolado
   */
  public CopilotTurn queueGeneration(CopilotSession session, JsonNode bundle, List<Map<String, Integer>> targets) {
    CopilotCaseRequestValidator.validateCases(session, bundle, targets);
    CallerIdentity actor = new CallerIdentity(AUTO_SERVICE, session.ownerUserId(), null, null);
    JsonNode patch = CopilotCaseRequestPatch.build(mapper, targets);
    return enqueuer.enqueue(session, UUID.randomUUID(),
        new TurnDraft(CopilotTurnKind.GENERATE_CASES, CopilotAuthor.COPILOT, patch, null,
            CopilotCaseRunner.PHASE_GENERATING, targets.size()), null, actor);
  }

  // El turno que ya existe con esa clave; vacío si es un pedido nuevo.
  private Optional<CopilotTurn> existingTurn(CopilotSession session, UUID idempotencyKey, CallerIdentity actor) {
    if (idempotencyKey == null) {
      throw new CopilotCaseException(VALIDATION, "Idempotency-Key es obligatoria");
    }
    requireOwner(session, actor);
    return store.findTurn(session.organizationId(), session.courseCohortId(), session.id(),
        CopilotTurnEnqueuer.turnIdOf(session, idempotencyKey));
  }

  // Reintentar un turno fallido vuelve a gastar modelo y a escribir el
  // borrador: pasa por los mismos controles que un pedido nuevo.
  private void requireRetryable(CopilotSession session, long revision, CallerIdentity actor) {
    requireOpen(session, actor);
    requireRevision(session, revision);
    requireNoTurnInFlight(session);
  }

  // Los objetivos del turno que todavía no tienen caso guardado: son los que
  // el reintento va a generar.
  private static List<Map<String, Integer>> missingTargets(CopilotSession session, CopilotTurn failed) {
    List<Map<String, Integer>> all = CopilotCaseRequestPatch.targetsOf(failed.patch());
    return all.subList(CopilotCaseProgress.savedOf(session.draftMeta(), failed.id(), all.size()), all.size());
  }

  private CopilotTurn replayed(CopilotSession session, UUID turnId) {
    return store.findTurn(session.organizationId(), session.courseCohortId(), session.id(), turnId)
        .orElseThrow(() -> new CopilotCaseException(SESSION_NOT_FOUND, "El turno de la clave ya no existe"));
  }

  private CopilotTurn existingOrNew(CopilotSession session, long revision, UUID idempotencyKey,
      CallerIdentity actor, JsonNode patch, List<Map<String, Integer>> targets) {
    requireOpen(session, actor);
    requireRevision(session, revision);
    requireNoTurnInFlight(session);
    CopilotCaseRequestValidator.validateCases(session, session.bundleDraft(), targets);
    return enqueuer.enqueue(session, CopilotTurnEnqueuer.turnIdOf(session, idempotencyKey),
        new TurnDraft(CopilotTurnKind.GENERATE_CASES, CopilotAuthor.TEACHER, patch, null,
            CopilotCaseRunner.PHASE_GENERATING, targets.size()), idempotencyKey, actor);
  }

  // Casos que va a recorrer el ensayo: el pedido, o todos menos los salteados.
  private static int rehearsalTotal(CopilotSession session, String focus) {
    return CopilotRehearsalPlan.indexesOf(focus, CopilotBundleView.goldenCasesOf(session.bundleDraft()).size(),
        CopilotDraftJson.metaOf(session.draftMeta())).size();
  }

  private void requireOwner(CopilotSession session, CallerIdentity actor) {
    if (!Objects.equals(session.ownerUserId(), actor.delegatedUserId())) {
      throw new CopilotCaseException(SESSION_NOT_FOUND, "La sesión no es del docente");
    }
  }

  private void requireOpen(CopilotSession session, CallerIdentity actor) {
    requireOwner(session, actor);
    if (session.stage().isTerminal()) {
      throw new CopilotCaseException(REVISION_CONFLICT, "La sesión ya terminó", session.revision());
    }
    if (session.isExpired(clock.instant())) {
      throw new CopilotCaseException(SESSION_EXPIRED, "La sesión venció");
    }
  }

  private static void requireRevision(CopilotSession session, long revision) {
    if (revision != session.revision()) {
      throw new CopilotCaseException(REVISION_CONFLICT, "La revisión cambió", session.revision());
    }
  }

  private void requireNoTurnInFlight(CopilotSession session) {
    if (store.hasInFlightTurn(session.id())) {
      throw new CopilotCaseException(TURN_IN_PROGRESS, "Ya hay un turno en curso en la sesión");
    }
  }
}
