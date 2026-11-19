package ar.edu.utn.frc.tup.piv.llm.application.service.copilot;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.EvaluatorAuthoringService;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotException.Conflict;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotException.Expired;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotException.NotFound;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotException.TurnLimit;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotException.Validation;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotException.Violation;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn.CopilotDraftJson;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotAuthor;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotSession;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotStage;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotStageRules;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurn;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurnKind;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurnStatus;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.context.CopilotSkillCatalog;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotFocus;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotInheritedRubric;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotPatchApplier;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotPatchAuthor;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotPatchOp;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotPatchParser;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotPatchViolation;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Casos de uso de la sesión del copiloto, sin HTTP. Valida, aplica la
 * idempotencia, la edición manual, las etapas y el handoff. Las operaciones
 * 8 y 9 están en CopilotCaseService.
 */
@Service
public class CopilotSessionService {

  /** Nombre de la cabecera de idempotencia, para los errores. */
  static final String IDEMPOTENCY_KEY = "Idempotency-Key";
  /** Código de la sesión inexistente o ajena. */
  static final String SESSION_NOT_FOUND = "COPILOT_SESSION_NOT_FOUND";
  /** Código del turno inexistente. */
  static final String TURN_NOT_FOUND = "COPILOT_TURN_NOT_FOUND";
  /** Código de la revisión vieja. */
  static final String REVISION_CONFLICT = "COPILOT_REVISION_CONFLICT";
  /** Código del turno en curso. */
  static final String TURN_IN_PROGRESS = "COPILOT_TURN_IN_PROGRESS";
  /** Código de la etapa incompleta. */
  static final String STAGE_INCOMPLETE = "COPILOT_STAGE_INCOMPLETE";
  /** Motivo por campo: el valor falta. */
  static final String REQUIRED = "REQUIRED";
  /** Motivo por campo: el valor es demasiado largo. */
  static final String TOO_LONG = "TOO_LONG";
  /** Motivo por campo: el foco no es una ruta del borrador. */
  static final String FOCUS_INVALID = "FOCUS_INVALID";
  /** Motivo por campo: la etapa no es válida para el movimiento pedido. */
  static final String STAGE_INVALID = "STAGE_INVALID";
  /** Motivo por campo: el valor no tiene forma. */
  static final String INVALID_VALUE = "INVALID_VALUE";
  /** Motivo por campo: el pedido de casos solo lo hace el chat o la operación
   * de casos. */
  static final String NOT_ALLOWED_FOR_AUTHOR = "NOT_ALLOWED_FOR_AUTHOR";
  /** Motivo por campo: la clave de skill no tiene versión disponible para el docente. */
  static final String SKILL_KEY_UNAVAILABLE = "SKILL_KEY_UNAVAILABLE";
  /** Largo máximo del texto del docente, en caracteres. */
  static final int MAX_TEXT = CopilotPolicy.MAX_MESSAGE_CHARS;

  /** Sesiones y turnos. */
  private final CopilotSessionStore store;
  /** Cola de autoría: encola los trabajos {@code COPILOT_TURN}. */
  private final EvaluatorAuthoringService queue;
  /** Dice si el curso tiene IA habilitada. */
  private final CourseAiGuard guard;
  /** Reloj del sistema. */
  private final Clock clock;
  /** Catálogo de skills del docente y control de skills en línea. */
  private final CopilotSkillCatalog skillCatalog;
  /** Rúbrica del curso que un desafío hereda, y si el desafío está congelado. */
  private final CopilotCourseRubric courseRubric;

  /**
   * @param storeParam sesiones y turnos
   * @param queueParam cola de autoría
   * @param guardParam guard de IA del curso
   * @param clockParam reloj del sistema
   * @param skillCatalogParam catálogo y control de skills
   * @param courseRubricParam rúbrica del curso que un desafío hereda
   */
  public CopilotSessionService(CopilotSessionStore storeParam, EvaluatorAuthoringService queueParam,
      CourseAiGuard guardParam, Clock clockParam,
      CopilotSkillCatalog skillCatalogParam, CopilotCourseRubric courseRubricParam) {
    this.courseRubric = courseRubricParam;
    this.store = storeParam;
    this.queue = queueParam;
    this.guard = guardParam;
    this.clock = clockParam;
    this.skillCatalog = skillCatalogParam;
  }

  // Sesión del docente sobre la que se opera: curso, sesión y quien pide.
  public record Ref(UUID courseId, UUID sessionId, CallerIdentity actor) {
  }

  // Mensaje del docente: revisión que vio, texto, foco y clave.
  public record TurnCommand(Long revision, String text, String focus, UUID idempotencyKey) {
  }

  // Edición manual: revisión que vio, operaciones y clave.
  public record DraftCommand(Long revision, JsonNode patch, UUID idempotencyKey) {
  }

  /**
   * Sesión con sus turnos recientes y el turno en curso, lista para la vista.
   *
   * @param session sesión
   * @param turns últimos turnos, del más viejo al más nuevo
   * @param pending turno en curso, o nulo
   * @param challenge estado del desafío de la sesión; nulo si no es de desafío
   */
  public record SessionSnapshot(CopilotSession session, List<CopilotTurn> turns, CopilotTurn pending,
      CopilotCourseRubric.ChallengeStatus challenge) {

    /**
     * Sesión sin estado de desafío.
     * @param sessionParam sesión
     * @param turnsParam últimos turnos
     * @param pendingParam turno en curso, o nulo
     */
    public SessionSnapshot(CopilotSession sessionParam, List<CopilotTurn> turnsParam, CopilotTurn pendingParam) {
      this(sessionParam, turnsParam, pendingParam, null);
    }
  }

  /** Resultado de crear o reanudar: la sesión y si se creó ahora.
   * @param snapshot sesión con su estado
   * @param created {@code true} si se creó; {@code false} si ya estaba activa
   * */
  public record Resumed(SessionSnapshot snapshot, boolean created) {
  }

  /** Estado de un turno y, si terminó, la sesión.
   * @param turn turno
   * @param session sesión, solo si el turno terminó; si no, nulo */
  public record TurnSnapshot(CopilotTurn turn, SessionSnapshot session) {
  }

  /** @param courseId curso
   * @param challengeId desafío, o nulo para la sesión del curso
   * @param actor docente
   * @return la sesión y si se creó */
public Resumed createOrResume(UUID courseId, UUID challengeId, CallerIdentity actor) {
    UUID organization = organization();
    UUID owner = owner(actor);
    guard.requireAi(courseId, AiCallDomain.CALIBRATION_COPILOT);
    Instant now = clock.instant();
    CopilotInheritedRubric inherited = challengeId == null ? null : courseRubric.inheritable(courseId);
    CopilotSession fresh = new CopilotSession(UUID.randomUUID(), organization, courseId, challengeId, owner,
        CopilotStage.SCOPE, bundleDraft(challengeId, inherited), CopilotDraftJson.toJson(initialMeta(challengeId,
        inherited), null, List.of()), 0, 0, now, now, CopilotPolicy.expiresAfter(now));
    var creation = store.createOrGetActive(fresh);
    if (creation.session().isExpired(now)) {
      throw new Expired("La sesión activa venció");
    }
    return new Resumed(snapshot(creation.session()), creation.created());
  }

  /**
   * La sesión activa del docente para el curso y desafío.
   *
   * @param courseId curso
   * @param challengeId desafío, o nulo para la sesión del curso
   * @param actor docente
   * @return la sesión activa
   */
  public SessionSnapshot active(UUID courseId, UUID challengeId, CallerIdentity actor) {
    UUID organization = organization();
    return store.findActive(organization, owner(actor), courseId, challengeId)
        .map(this::snapshot)
        .orElseThrow(() -> new NotFound(SESSION_NOT_FOUND, "No hay sesión activa para ese curso y desafío"));
  }

  /**
   * Una sesión propia del curso.
   *
   * @param courseId curso
   * @param sessionId sesión
   * @param actor docente
   * @return la sesión con sus turnos
   */
  public SessionSnapshot get(UUID courseId, UUID sessionId, CallerIdentity actor) {
    return snapshot(owned(courseId, sessionId, actor));
  }

  /** @param courseId curso
   * @param sessionId sesión
   * @param actor docente
   * @return la sesión; NotFound si es ajena o no existe */
public CopilotSession owned(UUID courseId, UUID sessionId, CallerIdentity actor) {
    return store.find(organization(), courseId, sessionId)
        .filter(session -> session.ownerUserId().equals(owner(actor)))
        .orElseThrow(() -> new NotFound(SESSION_NOT_FOUND, "La sesión no es del docente"));
  }

  /** @param ref sesión y docente
   * @param command mensaje, revisión, foco y clave
   * @return el turno en cola, o el existente con esa clave */
  public CopilotTurn submitTurn(Ref ref, TurnCommand command) {
    UUID courseId = ref.courseId();
    UUID sessionId = ref.sessionId();
    CallerIdentity actor = ref.actor();
    Long revision = command.revision();
    String text = command.text();
    String focus = command.focus();
    UUID idempotencyKey = command.idempotencyKey();
    CopilotSession session = owned(courseId, sessionId, actor);
    UUID turnId = turnIdOf(session, requireKey(idempotencyKey));
    Optional<CopilotTurn> existing = findTurn(session, turnId);
    if (existing.isPresent()) {
      if (existing.get().status() == CopilotTurnStatus.FAILED) {
        requireNoTurnInFlight(session);
        requeue(session, existing.get(), actor);
      }
      return findTurn(session, turnId).orElse(existing.get());
    }
    requireOpen(session);
    guard.requireAi(courseId, AiCallDomain.CALIBRATION_COPILOT);
    String message = requireText(text);
    String path = requireFocus(focus);
    requireNoTurnInFlight(session);
    if (CopilotPolicy.messageLimitReached(session.turnCount())) {
      throw new TurnLimit("La sesión alcanzó el límite de mensajes");
    }
    requireRevision(session, requireRevisionValue(revision));
    if (path != null && path.startsWith("proposal:")) {
      String proposalId = path.substring("proposal:".length());
      boolean pending = false;
      for (JsonNode proposal : session.draftMeta().path("pending_proposals")) {
        pending |= proposalId.equals(proposal.path("id").asText())
            && "PENDING".equals(proposal.path("status").asText());
      }
      if (!pending) {
        throw new Conflict("COPILOT_PROPOSAL_NOT_PENDING", "La propuesta ya no está pendiente");
      }
    }
    return enqueueMessage(session, turnId, message, path, actor, idempotencyKey);
  }

  /** @param courseId curso
   * @param sessionId sesión
   * @param turnId turno
   * @param actor docente
   * @return el turno y, si terminó, la sesión */
public TurnSnapshot turn(UUID courseId, UUID sessionId, UUID turnId, CallerIdentity actor) {
    CopilotSession session = owned(courseId, sessionId, actor);
    CopilotTurn turn = findTurn(session, turnId)
        .orElseThrow(() -> new NotFound(TURN_NOT_FOUND, "El turno no existe"));
    boolean finished = turn.status() == CopilotTurnStatus.SUCCEEDED || turn.status() == CopilotTurnStatus.FAILED;
    return new TurnSnapshot(turn, finished ? snapshot(session) : null);
  }

  /** @param ref sesión y docente
   * @param command revisión, operaciones y clave
   * @return la sesión con la edición aplicada */
  public SessionSnapshot patchDraft(Ref ref, DraftCommand command) {
    UUID courseId = ref.courseId();
    UUID sessionId = ref.sessionId();
    CallerIdentity actor = ref.actor();
    Long revision = command.revision();
    JsonNode patch = command.patch();
    UUID idempotencyKey = command.idempotencyKey();
    CopilotSession session = owned(courseId, sessionId, actor);
    UUID turnId = turnIdOf(session, requireKey(idempotencyKey));
    if (findTurn(session, turnId).isPresent()) {
      return get(courseId, sessionId, actor);
    }
    requireOpen(session);
    requireRevision(session, requireRevisionValue(revision));
    ObjectNode proposalMeta = session.draftMeta().deepCopy();
    JsonNode expanded = expandProposals(patch, proposalMeta);
    var parsed = CopilotPatchParser.parse(expanded, dimensionKeysOf(session));
    if (!parsed.valid()) {
      throw new Validation("El parche no es válido", violations(parsed.violations()));
    }
    if (parsed.ops().stream().anyMatch(CopilotPatchOp.RequestCases.class::isInstance)) {
      throw new Validation("Los casos se piden con la operación de casos",
          List.of(new Violation("/patch", NOT_ALLOWED_FOR_AUTHOR)));
    }
    var applied = CopilotPatchApplier.apply(session.bundleDraft(), CopilotDraftJson.metaOf(session.draftMeta()),
        parsed.ops(), new CopilotPatchApplier.Turn(CopilotPatchAuthor.TEACHER, null, nextTurnNo(session),
            skillCatalog.rulesFor(owner(actor)), inheritedFor(session, parsed.ops())));
    if (!applied.valid()) {
      throw new Validation("El parche no se puede aplicar", violations(applied.violations()));
    }
    Instant now = clock.instant();
    CopilotTurn edit = new CopilotTurn(turnId, session.id(), session.organizationId(), session.courseCohortId(), 0,
        CopilotAuthor.TEACHER, CopilotTurnKind.MANUAL_EDIT, null, CopilotDraftJson.opsToJson(parsed.ops()), null,
        null, CopilotTurnStatus.SUCCEEDED, null, null, null, null, null, idempotencyKey.toString(), now, now);
    var meta = CopilotDraftJson.toJson(applied.draftMeta(), proposalMeta, List.of());
    var outcome = store.applyTurnResult(new CopilotSessionStore.ApplyTurnResult(session.organizationId(),
        session.courseCohortId(), session.id(), requireRevisionValue(revision), null, edit, applied.bundleDraft(), meta, null, now));
    return applied(outcome, session.id());
  }

  private static JsonNode expandProposals(JsonNode patch, ObjectNode meta) {
    if (patch == null || !patch.isArray()) {
      return patch;
    }
    ArrayNode expanded = JsonNodeFactory.instance.arrayNode();
    for (JsonNode op : patch) {
      String name = op.path("op").asText();
      if (!"accept_proposal".equals(name) && !"reject_proposal".equals(name)) {
        expanded.add(op);
        continue;
      }
      String id = op.path("proposal_id").asText();
      ObjectNode found = null;
      for (JsonNode candidate : meta.path("pending_proposals")) {
        if (id.equals(candidate.path("id").asText()) && "PENDING".equals(candidate.path("status").asText())) {
          found = (ObjectNode) candidate;
          break;
        }
      }
      if (found == null) {
        throw new Conflict("COPILOT_PROPOSAL_NOT_PENDING", "La propuesta ya no está pendiente");
      }
      if ("reject_proposal".equals(name)) {
        found.put("status", "REJECTED");
      } else {
        JsonNode selected = op.has("ops") ? op.get("ops") : found.path("ops");
        if (!selected.isArray()) {
          throw new Validation("Operaciones inválidas", "/patch/ops", INVALID_VALUE);
        }
        selected.forEach(expanded::add);
        found.put("status", op.has("ops") ? "EDITED" : "ACCEPTED");
      }
    }
    return expanded;
  }

  /** @param ref sesión y docente
   * @param stageName etapa pedida, por nombre
   * @param revision revisión que vio el docente
   * @return la sesión en la nueva etapa */
  public SessionSnapshot changeStage(Ref ref, String stageName, Long revision) {
    UUID courseId = ref.courseId();
    UUID sessionId = ref.sessionId();
    CallerIdentity actor = ref.actor();
    CopilotSession session = owned(courseId, sessionId, actor);
    requireOpen(session);
    requireRevision(session, requireRevisionValue(revision));
    CopilotStage target = stageOf(stageName);
    boolean bundleValid = CopilotBundleCheck.check(session.bundleDraft()).valid();
    var checklist = CopilotStageRules.evaluate(session.bundleDraft(), CopilotDraftJson.metaOf(session.draftMeta()),
        bundleValid);
    checklist = CopilotStageRules.withPending(checklist, session.draftMeta());
    var move = CopilotStageRules.checkMove(session.stage(), target, checklist);
    if (!move.allowed()) {
      if (CopilotStageRules.STAGE_INCOMPLETE.equals(move.code())) {
        var errors = checklist.stream().filter(item -> item.stage() == session.stage())
            .flatMap(item -> item.items().stream()).filter(item -> !item.done())
            .map(item -> new Violation("checklist", item.code().name())).toList();
        throw new Conflict(STAGE_INCOMPLETE, "La etapa actual no está completa", errors);
      }
      throw new Validation("Movimiento de etapa no permitido", "stage", STAGE_INVALID);
    }
    Instant now = clock.instant();
    CopilotTurn change = new CopilotTurn(UUID.randomUUID(), session.id(), session.organizationId(),
        session.courseCohortId(), 0, CopilotAuthor.TEACHER, CopilotTurnKind.STAGE_CHANGE, null, null, null, null,
        CopilotTurnStatus.SUCCEEDED, null, null, null, null, null, null, now, now);
    var outcome = store.applyTurnResult(new CopilotSessionStore.ApplyTurnResult(session.organizationId(),
        session.courseCohortId(), session.id(), requireRevisionValue(revision), null, change, session.bundleDraft(), session.draftMeta(),
        target, now));
    return applied(outcome, session.id());
  }

  /**
   * Abandona la sesión y la borra (operación 11).
   *
   * @param courseId curso
   * @param sessionId sesión
   * @param actor docente
   */
  public void abandon(UUID courseId, UUID sessionId, CallerIdentity actor) {
    CopilotSession session = owned(courseId, sessionId, actor);
    if (!store.delete(session.organizationId(), courseId, session.id())) {
      throw new NotFound(SESSION_NOT_FOUND, "La sesión ya no existe");
    }
  }

  // La rúbrica heredable se lee solo si el borrador es de desafío o el parche
  // cambia el alcance: una sesión de curso no la necesita.
  private CopilotInheritedRubric inheritedFor(CopilotSession session, List<CopilotPatchOp> ops) {
    boolean needed = session.scopedChallengeId() != null
        || ops.stream().anyMatch(CopilotPatchOp.SetScope.class::isInstance);
    return needed ? courseRubric.inheritable(session.courseCohortId()) : null;
  }

  // Arma la vista de la sesión: sus turnos recientes y el que está en curso.
  private SessionSnapshot snapshot(CopilotSession session) {
    List<CopilotTurn> turns = store.recentTurns(session.organizationId(), session.courseCohortId(), session.id(),
        CopilotPolicy.RECENT_TURNS_IN_VIEW);
    CopilotTurn pending = null;
    for (CopilotTurn turn : turns) {
      if (turn.status().isInFlight()) {
        pending = turn;
      }
    }
    return new SessionSnapshot(session, turns, pending, courseRubric.statusOf(session));
  }

  // Guarda el turno del docente y lo encola. El id del turno y la clave del
  // trabajo coinciden en el primer intento.
  private CopilotTurn enqueueMessage(CopilotSession session, UUID turnId, String message, String focus,
      CallerIdentity actor, UUID idempotencyKey) {
    var job = queue.submit(new EvaluatorAuthoringService.Submission(session.courseCohortId(),
        AuthoringJobKind.COPILOT_TURN, payload(session, turnId), turnId, AiCallDomain.CALIBRATION_COPILOT), actor);
    Instant now = clock.instant();
    var insert = store.addTeacherTurn(session.organizationId(), session.courseCohortId(), session.id(),
        new CopilotTurn(turnId, session.id(), session.organizationId(), session.courseCohortId(), 0,
            CopilotAuthor.TEACHER, CopilotTurnKind.MESSAGE, message, null, null, focus, CopilotTurnStatus.PENDING,
            null, null, null, null, job.id(), idempotencyKey.toString(), now, now));
    return insert.orElseThrow(() -> new NotFound(SESSION_NOT_FOUND, "La sesión no es de ese curso")).turn();
  }

  // Un turno fallido vuelve a la cola con un trabajo nuevo; la clave del
  // trabajo incluye el anterior.
  private void requeue(CopilotSession session, CopilotTurn failed, CallerIdentity actor) {
    UUID jobKey = UUID.nameUUIDFromBytes((failed.id() + ":" + failed.jobId()).getBytes(StandardCharsets.UTF_8));
    var job = queue.submit(new EvaluatorAuthoringService.Submission(session.courseCohortId(),
        AuthoringJobKind.COPILOT_TURN, payload(session, failed.id()), jobKey, AiCallDomain.CALIBRATION_COPILOT),
        actor);
    store.requeueFailedTurn(session.organizationId(), session.courseCohortId(), session.id(), failed.id(), job.id());
  }

  private Optional<CopilotTurn> findTurn(CopilotSession session, UUID turnId) {
    return store.findTurn(session.organizationId(), session.courseCohortId(), session.id(), turnId);
  }

  private Map<String, String> payload(CopilotSession session, UUID turnId) {
    return Map.of("session_id", session.id().toString(), "turn_id", turnId.toString());
  }

  // Identidad del turno: la sesión y la clave. Así el reintento con la misma
  // clave llega al mismo turno.
  private static UUID turnIdOf(CopilotSession session, UUID idempotencyKey) {
    return UUID.nameUUIDFromBytes((session.id() + ":" + idempotencyKey).getBytes(StandardCharsets.UTF_8));
  }

  private int nextTurnNo(CopilotSession session) {
    List<CopilotTurn> last = store.recentTurns(session.organizationId(), session.courseCohortId(), session.id(), 1);
    return last.isEmpty() ? 1 : last.get(last.size() - 1).turnNo() + 1;
  }

  private SessionSnapshot applied(CopilotSessionStore.ApplyOutcome outcome, UUID sessionId) {
    if (outcome instanceof CopilotSessionStore.ApplyOutcome.Applied applied) {
      return snapshot(applied.session());
    }
    if (outcome instanceof CopilotSessionStore.ApplyOutcome.RevisionConflict conflict) {
      throw new Conflict(REVISION_CONFLICT, "La revisión cambió", conflict.currentRevision());
    }
    throw new NotFound(SESSION_NOT_FOUND, "La sesión " + sessionId + " ya no existe");
  }

  // Una sesión ya entregada o abandonada no admite cambios: 409 con la
  // revisión vigente, para que el front recargue y vea la etapa DONE.
  private void requireOpen(CopilotSession session) {
    if (session.stage() == CopilotStage.DONE || session.stage() == CopilotStage.ABANDONED) {
      throw new Conflict(REVISION_CONFLICT, "La sesión ya terminó", session.revision());
    }
    if (session.isExpired(clock.instant())) {
      throw new Expired("La sesión venció");
    }
  }

  private void requireNoTurnInFlight(CopilotSession session) {
    if (store.hasInFlightTurn(session.id())) {
      throw new Conflict(TURN_IN_PROGRESS, "Ya hay un turno en curso en la sesión");
    }
  }

  private static void requireRevision(CopilotSession session, long revision) {
    if (revision != session.revision()) {
      throw new Conflict(REVISION_CONFLICT, "La revisión cambió", session.revision());
    }
  }

  private static long requireRevisionValue(Long revision) {
    if (revision == null) {
      throw new Validation("Falta la revisión", "revision", REQUIRED);
    }
    return revision;
  }

  private static UUID requireKey(UUID idempotencyKey) {
    if (idempotencyKey == null) {
      throw new Validation("Falta la cabecera " + IDEMPOTENCY_KEY, IDEMPOTENCY_KEY, REQUIRED);
    }
    return idempotencyKey;
  }

  private static String requireText(String text) {
    if (text == null || text.isBlank()) {
      throw new Validation("El mensaje está vacío", "text", REQUIRED);
    }
    if (text.length() > MAX_TEXT) {
      throw new Validation("El mensaje supera el largo máximo", "text", TOO_LONG);
    }
    return text.strip();
  }

  private static String requireFocus(String focus) {
    if (focus == null) {
      return null;
    }
    try {
      CopilotFocus.parse(focus);
    } catch (IllegalArgumentException malformed) {
      throw new Validation("El foco está mal formado", "focus", FOCUS_INVALID, malformed);
    }
    return focus;
  }

  private static CopilotStage stageOf(String name) {
    for (CopilotStage stage : CopilotStage.values()) {
      if (stage.name().equals(name)) {
        return stage;
      }
    }
    throw new Validation("La etapa no existe", "stage", INVALID_VALUE);
  }

  private static List<Violation> violations(List<CopilotPatchViolation> found) {
    List<Violation> out = new ArrayList<>();
    for (CopilotPatchViolation violation : found) {
      out.add(new Violation(violation.path(), codeOf(violation)));
    }
    return out;
  }

  // Hacia el docente, una clave de skill fuera del catálogo se informa como
  // SKILL_KEY_UNAVAILABLE, el mismo motivo con que la entrega rechaza una clave
  // sin versión disponible.
  private static String codeOf(CopilotPatchViolation violation) {
    return CopilotPatchViolation.SKILL_UNKNOWN.equals(violation.code()) ? SKILL_KEY_UNAVAILABLE : violation.code();
  }

  private static Set<String> dimensionKeysOf(CopilotSession session) {
    Set<String> keys = new HashSet<>();
    JsonNode dimensions = session.bundleDraft().path("dimensions");
    dimensions.forEach(dimension -> keys.add(dimension.path("key").asText()));
    return keys;
  }

  // Un desafío empieza heredando las skills del curso (el docente puede elegir
  // otras, que las reemplazan, o ninguna) y su rúbrica: si el curso no tiene
  // calibración activa no hay nada que heredar y empieza con rúbrica propia.
  private static CopilotDraftMeta initialMeta(UUID challengeId, CopilotInheritedRubric inherited) {
    CopilotDraftMeta empty = CopilotDraftMeta.empty();
    return challengeId == null ? empty : new CopilotDraftMeta(empty.caseStatus(),
        CopilotDraftMeta.SkillsDecision.INHERIT, empty.summaryApproved(), !inherited.available(), empty.edits());
  }

  // El borrador de un desafío que hereda la rúbrica lleva las dimensiones del
  // curso, de solo lectura: con ellas se generan los casos. La entrega las
  // quita del bundle.
  private ObjectNode bundleDraft(UUID challengeId, CopilotInheritedRubric inherited) {
    ObjectNode bundle = JsonNodeFactory.instance.objectNode();
    bundle.put("schema_version", 2);
    bundle.put("kind", challengeId == null ? "COURSE" : "CHALLENGE");
    if (challengeId != null) {
      bundle.put("challenge_id", challengeId.toString());
    }
    ArrayNode dimensions = bundle.putArray("dimensions");
    if (inherited != null && inherited.available()) {
      inherited.copyOfDimensions().forEach(dimensions::add);
    }
    bundle.putArray("golden_cases");
    bundle.putArray("skills");
    return bundle;
  }

  private static UUID owner(CallerIdentity actor) {
    return Objects.requireNonNull(actor.delegatedUserId(), "El docente delegado es obligatorio");
  }

  private static UUID organization() {
    return OrganizationScopeContext.current()
        .orElseThrow(() -> new IllegalStateException("La sesión del copiloto no tiene organización fijada"));
  }
}
