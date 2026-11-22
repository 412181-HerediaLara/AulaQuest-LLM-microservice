package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.copilot.CopilotRequests;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.copilot.CopilotViews;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAuthoringDtos;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.copilot.CopilotViews.HandoffView;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.copilot.CopilotViews.SessionView;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.copilot.CopilotViews.TurnStatusView;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.copilot.CopilotViews.TurnView;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotException;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotHandoffService;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotSessionService;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases.CopilotCaseService;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidRubricBundleException;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotSession;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurn;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Copiloto de calibración del docente: sesión, turnos, edición manual, etapas,
 * casos y ensayo (contrato v1). Solo
 * docentes del curso con permiso de escritura; cada uno ve solo sus sesiones
 * (una ajena responde 404).
 */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}/calibration-copilot")
public class CalibrationCopilotController {

  /** Cabecera de idempotencia de los turnos y la edición manual. */
  private static final String IDEMPOTENCY_KEY = "Idempotency-Key";
  /** Permiso de escritura del copiloto. */
  private static final String CALIBRATION_WRITE = "llm.calibration.write";
  /** Motivo por campo: el valor falta o no tiene forma. */
  private static final String REQUIRED = "REQUIRED";
  /** Motivo por campo: la clave no es un UUID. */
  private static final String INVALID_VALUE = "INVALID_VALUE";
  /** Mensaje de la cabecera que falta, sin texto interno. */
  private static final String KEY_MESSAGE = "Falta o es inválida la cabecera Idempotency-Key";

  /** Sesiones, turnos, etapas y edición manual. */
  private final CopilotSessionService sessions;
  /** Casos y ensayo (operaciones 8 y 9). */
  private final CopilotCaseService cases;
  /** Entrega al servicio de calibración (operación 10). */
  private final CopilotHandoffService handoffs;
  /** Identidad del llamador. */
  private final GoldenSetAuthorization authorization;
  /** Docente del curso con escritura. */
  private final CourseAuthorization courseAuthorization;

  /**
   * @param sessionsParam sesiones, turnos, etapas y edición manual
   * @param casesParam casos y ensayo
   * @param handoffsParam entrega al servicio de calibración
   * @param authorizationParam identidad del llamador
   * @param courseAuthorizationParam docente del curso
   */
  public CalibrationCopilotController(CopilotSessionService sessionsParam, CopilotCaseService casesParam,
      CopilotHandoffService handoffsParam, GoldenSetAuthorization authorizationParam, CourseAuthorization courseAuthorizationParam) {
    this.sessions = sessionsParam;
    this.cases = casesParam;
    this.handoffs = handoffsParam;
    this.authorization = authorizationParam;
    this.courseAuthorization = courseAuthorizationParam;
  }

  /**
   * @param courseId curso
   * @param body desafío opcional
   * @return 201 si se creó la sesión; 200 si ya había una activa para ese curso
   * y desafío
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = CALIBRATION_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/sessions")
  public ResponseEntity<SessionView> createSession(@PathVariable UUID courseId,
      @RequestBody(required = false) CopilotRequests.CreateSession body) {
    var actor = teacher(courseId);
    var resumed = sessions.createOrResume(courseId, CopilotRequests.challengeOf(body), actor);
    return ResponseEntity.status(resumed.created() ? HttpStatus.CREATED : HttpStatus.OK)
        .body(CopilotViews.session(resumed.snapshot()));
  }

  /**
   * @param courseId curso
   * @param challengeId desafío, o nulo para la sesión del curso
   * @return la sesión activa, o 404
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = CALIBRATION_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping("/sessions/active")
  public SessionView activeSession(@PathVariable UUID courseId,
      @RequestParam(value = "challenge_id", required = false) UUID challengeId) {
    var actor = teacher(courseId);
    return CopilotViews.session(sessions.active(courseId, challengeId, actor));
  }

  /**
   * @param courseId curso
   * @param sessionId sesión
   * @return la sesión propia
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = CALIBRATION_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping("/sessions/{sessionId}")
  public SessionView session(@PathVariable UUID courseId, @PathVariable UUID sessionId) {
    var actor = teacher(courseId);
    return CopilotViews.session(sessions.get(courseId, sessionId, actor));
  }

  /** @param courseId curso
   * @param sessionId sesión
   * @param idempotencyKey clave de idempotencia, obligatoria
   * @param body mensaje, revisión y foco
   * @return 202 con el turno en cola */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = CALIBRATION_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/sessions/{sessionId}/turns")
  public ResponseEntity<TurnView> submitTurn(@PathVariable UUID courseId, @PathVariable UUID sessionId,
      @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
      @RequestBody CopilotRequests.Turn body) {
    var actor = teacher(courseId);
    CopilotTurn turn = sessions.submitTurn(new CopilotSessionService.Ref(courseId, sessionId, actor),
        new CopilotSessionService.TurnCommand(body.revision(), body.text(), body.focus(), key(idempotencyKey)));
    return ResponseEntity.status(HttpStatus.ACCEPTED).body(CopilotViews.turn(turn));
  }

  /**
   * @param courseId curso
   * @param sessionId sesión
   * @param turnId turno
   * @return el turno, y la sesión si el turno terminó
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = CALIBRATION_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping("/sessions/{sessionId}/turns/{turnId}")
  public TurnStatusView turn(@PathVariable UUID courseId, @PathVariable UUID sessionId,
      @PathVariable UUID turnId) {
    var actor = teacher(courseId);
    return CopilotViews.turnStatus(sessions.turn(courseId, sessionId, turnId, actor));
  }

  /** @param courseId curso
   * @param sessionId sesión
   * @param idempotencyKey clave de idempotencia, obligatoria
   * @param body revisión y operaciones
   * @return 200 con la sesión editada */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = CALIBRATION_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PatchMapping("/sessions/{sessionId}/draft")
  public SessionView patchDraft(@PathVariable UUID courseId, @PathVariable UUID sessionId,
      @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
      @RequestBody CopilotRequests.Draft body) {
    var actor = teacher(courseId);
    return CopilotViews.session(sessions.patchDraft(new CopilotSessionService.Ref(courseId, sessionId, actor),
        new CopilotSessionService.DraftCommand(body.revision(), body.patch(), key(idempotencyKey))));
  }

  /**
   * @param courseId curso
   * @param sessionId sesión
   * @param body etapa pedida y revisión
   * @return 200 con la sesión en la etapa pedida
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = CALIBRATION_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/sessions/{sessionId}/stage")
  public SessionView changeStage(@PathVariable UUID courseId, @PathVariable UUID sessionId,
      @RequestBody CopilotRequests.Stage body) {
    var actor = teacher(courseId);
    return CopilotViews.session(sessions.changeStage(new CopilotSessionService.Ref(courseId, sessionId, actor),
        body.stage(), body.revision()));
  }

  /** @param courseId curso
   * @param sessionId sesión
   * @param idempotencyKey clave de idempotencia, obligatoria
   * @param body revisión y objetivos
   * @return 202 con el turno de generación */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = CALIBRATION_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/sessions/{sessionId}/cases:generate")
  public ResponseEntity<TurnView> generateCases(@PathVariable UUID courseId, @PathVariable UUID sessionId,
      @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
      @RequestBody CopilotRequests.Cases body) {
    var actor = teacher(courseId);
    CopilotSession session = sessions.owned(courseId, sessionId, actor);
    List<Map<String, Integer>> targets = body.cases() == null ? null
        : body.cases().stream().map(item -> item == null ? null : item.targets()).toList();
    CopilotTurn turn = cases.generate(session, revision(body.revision()), targets, actor, key(idempotencyKey));
    return ResponseEntity.status(HttpStatus.ACCEPTED).body(CopilotViews.turn(turn));
  }

  /** @param courseId curso
   * @param sessionId sesión
   * @param index caso a ensayar, desde 0
   * @param idempotencyKey clave de idempotencia, obligatoria
   * @param body revisión
   * @return 202 con el turno de ensayo */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = CALIBRATION_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/sessions/{sessionId}/cases/{index}:rehearse")
  public ResponseEntity<TurnView> rehearseCase(@PathVariable UUID courseId, @PathVariable UUID sessionId,
      @PathVariable int index,
      @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
      @RequestBody CopilotRequests.Rehearse body) {
    return rehearse(courseId, sessionId, index, idempotencyKey, body);
  }

  /** @param courseId curso
   * @param sessionId sesión
   * @param idempotencyKey clave de idempotencia, obligatoria
   * @param body revisión
   * @return 202 con el turno de ensayo */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = CALIBRATION_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/sessions/{sessionId}/cases:rehearse")
  public ResponseEntity<TurnView> rehearseAll(@PathVariable UUID courseId, @PathVariable UUID sessionId,
      @RequestHeader(value = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
      @RequestBody CopilotRequests.Rehearse body) {
    return rehearse(courseId, sessionId, null, idempotencyKey, body);
  }

  /** Entrega la sesión a calibración; B3 crea el borrador.
   * @param courseId curso
   * @param sessionId sesión
   * @param body revisión que vio el docente
   * @return 200 con el id del borrador; 422 con las rutas si B3 rechaza */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = CALIBRATION_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/sessions/{sessionId}/handoff")
  public ResponseEntity<HandoffView> handoff(@PathVariable UUID courseId, @PathVariable UUID sessionId,
      @RequestBody CopilotRequests.Handoff body) {
    var actor = teacher(courseId);
    try {
      return ResponseEntity.ok(new HandoffView(handoffs.handoff(courseId, sessionId, body.revision(), actor)));
    } catch (InvalidRubricBundleException invalid) {
      throw RubricAuthoringDtos.coded(invalid);
    }
  }

  /**
   * Abandona y borra la sesión.
   *
   * @param courseId curso
   * @param sessionId sesión
   * @return 204
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = CALIBRATION_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @DeleteMapping("/sessions/{sessionId}")
  public ResponseEntity<Void> abandon(@PathVariable UUID courseId, @PathVariable UUID sessionId) {
    var actor = teacher(courseId);
    sessions.abandon(courseId, sessionId, actor);
    return ResponseEntity.noContent().build();
  }

  private ResponseEntity<TurnView> rehearse(UUID courseId, UUID sessionId, Integer index, String idempotencyKey,
      CopilotRequests.Rehearse body) {
    var actor = teacher(courseId);
    CopilotSession session = sessions.owned(courseId, sessionId, actor);
    CopilotTurn turn = cases.rehearse(session, revision(body.revision()), index, actor, key(idempotencyKey));
    return ResponseEntity.status(HttpStatus.ACCEPTED).body(CopilotViews.turn(turn));
  }

  private CallerIdentity teacher(UUID courseId) {
    CallerIdentity actor = authorization.requirePermittedUser();
    courseAuthorization.requireCourseMutation(courseId, actor);
    return actor;
  }

  // La cabecera es obligatoria y tiene que ser un UUID: si no, 400
  // COPILOT_VALIDATION.
  private static UUID key(String header) {
    if (header == null || header.isBlank()) {
      throw new CopilotException.Validation(KEY_MESSAGE, IDEMPOTENCY_KEY, REQUIRED);
    }
    try {
      return UUID.fromString(header.strip());
    } catch (IllegalArgumentException malformed) {
      throw new CopilotException.Validation(KEY_MESSAGE, IDEMPOTENCY_KEY, INVALID_VALUE, malformed);
    }
  }

  // La revisión es obligatoria en los cuerpos de casos y ensayo.
  private static long revision(Long revision) {
    if (revision == null) {
      throw new CopilotException.Validation("Falta la revisión", "revision", REQUIRED);
    }
    return revision;
  }
}
