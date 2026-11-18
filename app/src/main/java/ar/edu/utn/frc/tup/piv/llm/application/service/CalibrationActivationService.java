package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CalibrationConflictException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuditRecordPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ChallengeCalibrationAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationAutoActivationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationHierarchyPort;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CourseBaseline;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Activa una calibración y migra los desafíos confirmados por el docente a esa
 * versión. */
@Service
public class CalibrationActivationService implements CalibrationAutoActivationPort {
  /** Identificador del servicio que activa sola una calibración aprobada. */
  static final String SYSTEM_SERVICE_ID = "llm-service";
  /** Marca la corrida de calibración como activa para el curso. */
  private final CalibrationWorkflowService workflow;
  /** Migra las asignaciones calibración↔desafío de los desafíos aprobados. */
  private final ChallengeCalibrationAssignmentPort assignments;
  /** Valida y consume el token de confirmación de la migración. */
  private final CalibrationMigrationConfirmation confirmations;
  /** Registro de auditoría de la migración de desafíos. */
  private final AuditRecordPort audit;
  /** Versión de skills con la que corrió cada calibración. */
  private final CalibrationSkillsVersions skillsVersions;
  /** Expiración de calibraciones. */
  private final CalibrationExpirationService expiration;
  /** Corridas de calibración, para leer los targets rubric/golden del run
   * activado. */
  private final ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunTargetsPort runs;
  /** Persistencia de la baseline inmutable del curso. */
  private final CalibrationHierarchyPort hierarchy;

  /** @param workflowParam servicio de flujo de calibración, para activar
   * @param migrationParam asignaciones calibración-desafío y token
   * @param auditParam repositorio de auditoría
   * @param skillsVersionsParam versión de skills de cada corrida
   * @param expirationParam expiración de calibraciones
   * @param baselineParam corridas, baseline del curso y publicación del hecho
   */
  @org.springframework.beans.factory.annotation.Autowired
  public CalibrationActivationService(
      CalibrationWorkflowService workflowParam,
      CalibrationChallengeMigration migrationParam,
      AuditRecordPort auditParam,
      CalibrationSkillsVersions skillsVersionsParam,
      CalibrationExpirationService expirationParam,
      CalibrationBaselinePersistence baselineParam) {
    this.workflow = Objects.requireNonNull(workflowParam, "workflow es obligatorio");
    this.assignments = Objects.requireNonNull(migrationParam.assignments(), "assignments es obligatorio");
    this.confirmations =
        Objects.requireNonNull(migrationParam.confirmations(), "confirmations es obligatorio");
    this.audit = Objects.requireNonNull(auditParam, "audit es obligatorio");
    this.skillsVersions = Objects.requireNonNull(skillsVersionsParam, "skillsVersions es obligatorio");
    this.expiration = Objects.requireNonNull(expirationParam, "expiration es obligatorio");
    CalibrationBaselinePersistence requiredBaseline =
        Objects.requireNonNull(baselineParam, "baseline es obligatorio");
    this.runs = Objects.requireNonNull(requiredBaseline.runs(), "baseline.runs es obligatorio");
    this.hierarchy = Objects.requireNonNull(requiredBaseline.hierarchy(), "baseline.hierarchy es obligatorio");
  }

  /** Activa la calibración indicada para el curso y migra a ella los desafíos.
   * @param courseId id del curso/cohorte
   * @param runId id de la corrida de calibración a activar
   * @param actor docente que confirma la activación
   * @param confirmationToken token de confirmación emitido para esta migración
   * @param selectedChallenges desafíos que el docente eligió migrar */
  @Transactional
  public void activateAndMigrate(
      UUID courseId,
      UUID runId,
      CallerIdentity actor,
      String confirmationToken,
      Set<UUID> selectedChallenges) {
    if (runs.isChallengeRun(courseId, runId)) {
      throw new CalibrationConflictException("CALIBRATION_RUN_IS_CHALLENGE",
          "La corrida es la calibración propia de un desafío: no se activa como del curso");
    }
    // Con el lock del curso, un PUT de skills no puede colarse entre este
    // chequeo y la activación: o espera, o ya cambió las skills y se ve acá.
    skillsVersions.lockCourse(courseId);
    if (skillsVersions.isOutdated(runId, courseId)) {
      expiration.expireRunBySkills(runId);
      throw new CalibrationConflictException("CALIBRATION_RECALIBRATION_REQUIRED",

          "La calibración se corrió con otro conjunto de skills: hay que recalibrar");
    }
    Set<UUID> approvedChallenges =
        confirmations.consume(confirmationToken, courseId, runId, selectedChallenges);
    workflow.activate(courseId, runId, actor);
    skillsVersions.alignToRun(courseId, runId);
    persistCourseBaseline(courseId, runId, actor);
    int migrated = assignments.migrate(courseId, runId, approvedChallenges);
    audit.record(
        "calibration.challenges-migrated",
        "calibration-run",
        runId,
        actor,
        "{\"courseId\":\""
            + courseId
            + "\",\"requestedCount\":"
            + approvedChallenges.size()
            + ",\"migratedCount\":"
            + migrated
            + "}");
  }

  /** Activa sola una corrida aprobada, como la activación manual pero sin
   * migrar desafíos ni pedir token; atribuida al docente que la encoló.
   * @param courseId curso propietario de la corrida
   * @param runId corrida aprobada
   * @return true si quedó activada; false si las skills del curso cambiaron
   */
  @Override
  @Transactional
  public boolean activateIfCurrent(UUID courseId, UUID runId) {
    if (runs.isChallengeRun(courseId, runId)) {
      // Una corrida de desafío rige a su desafío, nunca al curso.
      return false;
    }
    skillsVersions.lockCourse(courseId);
    if (skillsVersions.isOutdated(runId, courseId)) {
      return false;
    }
    UUID creator =
        runs.createdBy(courseId, runId)
            .orElseThrow(() -> new IllegalStateException("La corrida no existe en el curso"));
    CallerIdentity system =
        new CallerIdentity(SYSTEM_SERVICE_ID, creator, UUID.randomUUID().toString(), null);
    workflow.activate(courseId, runId, system);
    skillsVersions.alignToRun(courseId, runId);
    persistCourseBaseline(courseId, runId, system);
    return true;
  }

  /** Crea la baseline inmutable del curso a partir de los targets rubric/golden
   * del run activado y la persiste con el docente autenticado como actor.
   * @param courseId id del curso/cohorte
   * @param runId id de la corrida ya activada
   * @param actor docente que confirma la activación */
  private void persistCourseBaseline(
      UUID courseId, UUID runId, CallerIdentity actor) {
    var run =
        runs.findTargets(courseId, runId)
            .orElseThrow(
                () ->
                    CatalogCodes.calibrationConflict(
                        CatalogCodes.CALIBRATION_RUN_NOT_FOUND,
                        Map.of("courseId", courseId, "runId", runId)));
    if (run.rubricVersionId() == null || run.goldenSetVersionId() == null) {
      throw CatalogCodes.calibrationConflict(
          CatalogCodes.CALIBRATION_RUN_TARGETS_MISSING, Map.of("courseId", courseId, "runId", runId));
    }
    hierarchy.saveBaseline(
        new CourseBaseline(
            UUID.randomUUID(),
            courseId,
            runId,
            run.rubricVersionId(),
            run.goldenSetVersionId(),
            null),
        actor);
  }
}
