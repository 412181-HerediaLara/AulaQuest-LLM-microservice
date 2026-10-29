package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CalibrationConflictException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CalibrationRejectedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunView;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuditRecordPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationHierarchyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ChallengeSubcalibrationPort;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

// Un desafío puede tener su propia calibración (con su Golden Set) o, si no,
// hereda la activa del curso (D-07 a D-09). La propia se corre sobre la base
// vigente del curso y solo rige para ese desafío cuando el docente la activa.
/** Calibración propia de un desafío: correrla, activarla o volver a heredar. */
@Service
public class ChallengeSubcalibrationService {
  /** Estado de una corrida aprobada. */
  private static final String PASSED = "PASSED";
  /** Borrador y base del curso. */
  private final CalibrationHierarchyPort hierarchy;
  /** Corridas propias y asignaciones de cada desafío. */
  private final ChallengeSubcalibrationPort subcalibrations;
  /** Encola la corrida con las mismas reglas que las del curso. */
  private final CalibrationRunService runs;
  /** Registro de activaciones y vueltas a heredar. */
  private final AuditRecordPort audit;
  /** Evaluador elegido por el curso: es el que se calibra, como en el curso. */
  private final CourseEvaluatorCalibrationService courseEvaluators;

  /** @param hierarchyParam borrador y base del curso
   * @param subcalibrationsParam corridas propias y asignaciones
   * @param runsParam corridas de calibración
   * @param auditParam auditoría
   * @param courseEvaluatorsParam evaluador del curso */
  public ChallengeSubcalibrationService(CalibrationHierarchyPort hierarchyParam,
      ChallengeSubcalibrationPort subcalibrationsParam, CalibrationRunService runsParam,
      AuditRecordPort auditParam, CourseEvaluatorCalibrationService courseEvaluatorsParam) {
    this.hierarchy = hierarchyParam;
    this.subcalibrations = subcalibrationsParam;
    this.runs = runsParam;
    this.audit = auditParam;
    this.courseEvaluators = courseEvaluatorsParam;
  }

  /** Corre la calibración propia del desafío con su Golden Set y el mismo
   * modelo que calibra el curso (su evaluador o, si no eligió, el candidato global).
   * @param request curso, desafío, clave y docente
   * @return la corrida encolada */
  @Transactional
  public CalibrationRunView start(Start request) {
    UUID courseId = request.courseId();
    UUID challengeId = request.challengeId();
    var overlay = hierarchy.findOverlay(courseId, challengeId).orElseThrow(
        () -> new CalibrationConflictException("CALIBRATION_CHALLENGE_DRAFT_REQUIRED",
            "Creá primero el borrador de calibración del desafío"));
    if (!overlay.skills().isEmpty() || !overlay.dimensions().isEmpty()) {
      // El perfil efectivo con skills y pesos propios (D-49, D-160) todavía no
      // existe: correr ignorándolos mostraría una calibración que no es la que
      // rige.
      throw new CalibrationRejectedException("CALIBRATION_OVERLAY_CHANGE_UNSUPPORTED",
          "Por ahora la calibración propia del desafío solo admite reemplazar el Golden Set");
    }
    UUID active = subcalibrations.activeCourseRun(courseId).orElseThrow(
        () -> new CalibrationConflictException("CALIBRATION_PRECONDITION_REQUIRED",
            "El curso necesita una calibración activa y aprobada antes de calibrar un desafío"));
    var baseline = hierarchy.findBaseline(courseId, active).orElseThrow(
        () -> CatalogCodes.calibrationConflict(CatalogCodes.CALIBRATION_PRECONDITION_REQUIRED, Map.of()));
    if (!baseline.id().equals(overlay.baselineId())) {
      throw new CalibrationConflictException("CALIBRATION_REBASE_REQUIRED",
          "El borrador parte de una calibración anterior del curso: actualizalo (rebase) antes de correrlo");
    }
    UUID model = courseEvaluators.courseEvaluator(courseId).or(subcalibrations::calibrationTarget).orElseThrow(
        () -> new CalibrationConflictException("CALIBRATION_MODEL_NOT_SELECTED",
            "El administrador debe seleccionar un modelo candidato para calibrar"));
    var run = runs.enqueue(new CalibrationRunService.EnqueueRequest(courseId, baseline.rubricVersionId(),
        overlay.goldenSetVersionId(), model, request.idempotencyKey(), request.actor()));
    subcalibrations.markChallengeScope(run.identity().id());
    subcalibrations.recordRun(courseId, challengeId, overlay.id(), run.identity().id(),
        request.actor().delegatedUserId());
    return run;
  }

  /** Hace que una corrida propia aprobada rija para el desafío.
   * @param courseId curso
   * @param challengeId desafío
   * @param runId corrida propia aprobada
   * @param actor docente */
  @Transactional
  public void activate(UUID courseId, UUID challengeId, UUID runId, CallerIdentity actor) {
    String state = subcalibrations.runState(courseId, challengeId, runId).orElseThrow(
        () -> new ResourceNotFoundException("La corrida no es una calibración de este desafío"));
    if (!PASSED.equals(state)) {
      throw new CalibrationConflictException("CALIBRATION_RUN_NOT_PASSED",
          "Solo se activa una calibración aprobada (estado: " + state + ")");
    }
    governOrFail(courseId, challengeId, runId);
    subcalibrations.activeSlot(courseId, challengeId, runId);
    record("calibration.challenge-activated", runId, actor, courseId, challengeId);
  }

  /** El desafío deja su calibración propia y vuelve a la activa del curso.
   * @param courseId curso
   * @param challengeId desafío
   * @param actor docente */
  @Transactional
  public void inherit(UUID courseId, UUID challengeId, CallerIdentity actor) {
    UUID active = subcalibrations.activeCourseRun(courseId).orElseThrow(
        () -> new CalibrationConflictException("CALIBRATION_PRECONDITION_REQUIRED",
            "El curso no tiene una calibración activa para heredar"));
    governOrFail(courseId, challengeId, active);
    subcalibrations.activeSlot(courseId, challengeId, null);
    record("calibration.challenge-inherits-course", active, actor, courseId, challengeId);
  }

  /** @param courseId curso
   * @param challengeId desafío
   * @return qué calibración rige al desafío y de dónde viene */
  public Governing governing(UUID courseId, UUID challengeId) {
    Optional<UUID> own = subcalibrations.activeRun(courseId, challengeId);
    if (own.isPresent()) {
      return new Governing(Source.CHALLENGE, own.get());
    }
    Optional<UUID> course = subcalibrations.governingRun(courseId, challengeId)
        .or(() -> subcalibrations.activeCourseRun(courseId));
    return course.map(run -> new Governing(Source.COURSE, run)).orElse(new Governing(Source.NONE, null));
  }

  private void governOrFail(UUID courseId, UUID challengeId, UUID runId) {
    if (!subcalibrations.govern(courseId, challengeId, runId)) {
      throw new CalibrationConflictException("CALIBRATION_CHALLENGE_LOCKED",
          "El desafío ya tiene intentos calificados: sigue con la calibración con la que empezaron");
    }
  }

  private void record(String action, UUID runId, CallerIdentity actor, UUID courseId, UUID challengeId) {
    audit.record(action, "calibration-run", runId, actor,
        "{\"courseId\":\"" + courseId + "\",\"challengeId\":\"" + challengeId + "\"}");
  }

  /** @param courseId curso
   * @param challengeId desafío
   * @param idempotencyKey clave del pedido
   * @param actor docente */
  public record Start(UUID courseId, UUID challengeId, UUID idempotencyKey, CallerIdentity actor) { }

  /** De dónde sale la calibración que rige al desafío. */
  public enum Source {
    /** Su calibración propia. */
    CHALLENGE,
    /** La del curso (heredada). */
    COURSE,
    /** Ninguna todavía. */
    NONE
  }

  /** @param source de dónde sale
   * @param runId corrida que rige, o {@code null} */
  public record Governing(Source source, UUID runId) { }
}
