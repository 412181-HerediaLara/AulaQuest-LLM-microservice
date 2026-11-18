package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.calibration.TeacherKeyCalibration;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunTarget;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunView;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuditRecordPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationReproducibilityPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunManagementPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EffectiveRubricConfigurationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GoldenSetReferencePort;
import ar.edu.utn.frc.tup.piv.llm.application.skill.CalibrationSkillProfileSnapshotService;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.GoldenSetRules;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.security.SecureRandom;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Encola, activa y consulta corridas de calibración de curso. */
@Service
public class CalibrationRunService {
  /** Repositorio de corridas de calibración. */
  private final CalibrationRunManagementPort runs;
  /** Repositorio de artefactos de reproducibilidad (snapshot de settings por
   * corrida). */
  private final CalibrationReproducibilityPort artifacts;
  /** Registro de auditoría del encolado de corridas. */
  private final AuditRecordPort audit;
  /** Mapper Jackson usado para serializar el snapshot de reproducibilidad. */
  private final ObjectMapper json;
  /** Repositorio del golden set, para validar que tenga casos suficientes antes
   * de encolar. */
  private final GoldenSetReferencePort goldenSets;
  /** Resuelve las claves de dimensión de la rúbrica seleccionada. */
  private final EffectiveRubricConfigurationPort rubrics;
  /** Versioned skill and effective profile snapshot orchestration. */
  private final CalibrationSkillProfileSnapshotService skillProfileSnapshots;
  /** Pagada por el docente (fase 4c), o {@code null}. */
  private TeacherKeyCalibration teacherKeys;
  /** Detecta skills cambiadas, o {@code null}. */
  private CalibrationSkillsVersions skillsVersions;
  /** Generador de semillas para las corridas de estabilidad. */
  private final SecureRandom random = new SecureRandom();

  /** @param courseId curso propietario
   * @param rubricVersionId rúbrica a evaluar
   * @param goldenSetVersionId golden set aplicable
   * @param modelDeploymentId despliegue de modelo
   * @param idempotencyKey clave de idempotencia
   * @param actor docente solicitante */
  public record EnqueueRequest(
      UUID courseId,
      UUID rubricVersionId,
      UUID goldenSetVersionId,
      UUID modelDeploymentId,
      UUID idempotencyKey,
      CallerIdentity actor) { }

  /** Se lanza cuando el golden set del curso no llega al mínimo de casos
   * exigido. */
  public static class IncompleteGoldenSetException extends RuntimeException {
    /** Versión de serialización, fija porque la clase no persiste estado. */
    private static final long serialVersionUID = 1L;

    /** @param message detalle del golden set incompleto */
    public IncompleteGoldenSetException(String message) {
      super(message);
    }
  }

  CalibrationRunService(
      CalibrationRunManagementPort runsParam,
      CalibrationReproducibilityPort artifactsParam,
      AuditRecordPort auditParam,
      ObjectMapper jsonParam,
      GoldenSetReferencePort goldenSetsParam,
      EffectiveRubricConfigurationPort rubricsParam,
      CalibrationSkillProfileSnapshotService skillProfileSnapshotsParam) {
    this.runs = runsParam;
    this.artifacts = artifactsParam;
    this.audit = auditParam;
    this.json = jsonParam;
    this.goldenSets = goldenSetsParam;
    this.rubrics = rubricsParam;
    this.skillProfileSnapshots = skillProfileSnapshotsParam;
  }

  /** @param teacherKeysParam calibración pagada por la key del docente */
  @org.springframework.beans.factory.annotation.Autowired(required = false)
  void setTeacherKeys(TeacherKeyCalibration teacherKeysParam) {
    this.teacherKeys = teacherKeysParam;
  }

  /** @param skillsVersionsParam detecta si las skills del curso cambiaron */
  @org.springframework.beans.factory.annotation.Autowired(required = false)
  void setSkillsVersions(CalibrationSkillsVersions skillsVersionsParam) {
    this.skillsVersions = skillsVersionsParam;
  }

  /** Quién paga una corrida con la key del docente.
   * @param owner docente dueño de la key
   * @param termsVersion términos que aceptó al lanzarla */
  public record TeacherFunding(UUID owner, String termsVersion) { }

  /** Encola una corrida de calibración para el curso.
   * @param request solicitud de calibración
   * @return corrida encolada */
  @Transactional
  public CalibrationRunView enqueue(EnqueueRequest request) {
    return enqueue(request, null);
  }

  /** Encola una corrida que paga la key del docente: valida la key y deja
   * dicho quién la paga en cada corrida del grupo.
   * @param request solicitud de calibración; su modelo es el de la key
   * @param funding quién paga, o {@code null} si paga la organización
   * @return corrida encolada */
  @Transactional
  public CalibrationRunView enqueue(EnqueueRequest request, TeacherFunding funding) {
    if (funding != null) {
      teacherKeys.admit(request.courseId(), request.modelDeploymentId(), funding.owner(), funding.termsVersion());
    }
    UUID courseId = request.courseId();
    UUID rubricVersionId = request.rubricVersionId();
    UUID goldenSetVersionId = request.goldenSetVersionId();
    UUID modelDeploymentId = request.modelDeploymentId();
    UUID idempotencyKey = request.idempotencyKey();
    CallerIdentity actor = request.actor();
    if (goldenSets != null && goldenSets.countCases(goldenSetVersionId) < GoldenSetRules.MIN_GOLDEN_SET_CASES) {
      throw new CodedException(
          CatalogCodes.LLM_CALIBRATION_GOLDEN_SET_TOO_SMALL,
          "El golden set debe tener al menos "
              + GoldenSetRules.MIN_GOLDEN_SET_CASES + " casos.");
    }
    if (goldenSets != null && rubrics != null) {
      var keys = rubrics.effectiveDimensions(rubricVersionId).stream()
          .map(RubricDraftService.DimensionCustomInput::key).toList();
      if (!goldenSets.hasCompleteReferenceScores(goldenSetVersionId, keys)) {
        throw new IncompleteGoldenSetException(
            "El Golden Set no tiene referencias humanas completas para cada dimensión de la rúbrica");
      }
    }
    // Provider SDKs accept a 32-bit seed (Gemini converts it to int
    // internally). Persist only that portable range so a calibration
    // never fails before its first invocation.
    var run =
        runs.createCourseRun(
            courseId,
            new CalibrationRunTarget(rubricVersionId, goldenSetVersionId, modelDeploymentId),
            idempotencyKey,
            actor.delegatedUserId(),
            random.nextInt(Integer.MAX_VALUE));
    UUID existingModel = run.targets().modelDeploymentId();
    if (existingModel != null && !existingModel.equals(modelDeploymentId)) {
      // Clave repetida con otro modelo: la corrida que ya existe queda intacta (sin
      // reatar su perfil ni auditar); el controlador responde el 409 si se eligió.
      return run;
    }
    if (funding != null) {
      teacherKeys.mark(List.of(run.id()), funding.owner(), funding.termsVersion());
    }
    var reproducibilitySnapshot = java.util.Map.of("policyVersion", "v1", "seed", "stored");
    artifacts.snapshot(run.id(), json.valueToTree(reproducibilitySnapshot), "");
    if (skillProfileSnapshots != null) {
      UUID profileSnapshotId = captureProfile(
          run.id(), courseId, modelDeploymentId, rubricVersionId, goldenSetVersionId, actor);
      runs.bindEffectiveProfile(run.id(), profileSnapshotId);
    }
    audit.record(
        "calibration.queued",
        "calibration-run",
        run.id(),
        actor,
        "{\"courseId\":\""
            + courseId
            + "\",\"rubricVersionId\":\""
            + rubricVersionId
            + "\",\"goldenSetVersionId\":\""
            + goldenSetVersionId
            + "\",\"modelDeploymentId\":\""
            + modelDeploymentId
            + "\"}");
    return run;
  }

  private UUID captureProfile(
      UUID runId, UUID courseId, UUID deploymentId, UUID rubricVersionId,
      UUID goldenSetVersionId, CallerIdentity actor) {
    return skillProfileSnapshots.capture(
        new CalibrationSkillProfileSnapshotService
            .CaptureCommand(runId, courseId, null, deploymentId, rubricVersionId,
                goldenSetVersionId, null, actor.requestId(), actor.traceparent()));
  }

  /** @param courseId id del curso/cohorte
   * @param runId id de la corrida de calibración
   * @return la corrida solicitada
   * @throws ResourceNotFoundException si la corrida no existe en ese curso */
  @Transactional(readOnly = true)
  public CalibrationRunView get(UUID courseId, UUID runId) {
    return runs.find(courseId, runId)
        .map(this::markSkillsOutdated)
        .orElseThrow(() -> new ResourceNotFoundException("La calibración no existe en el curso"));
  }

  /** @param courseId id del curso/cohorte
   * @return todas las corridas de calibración del curso */
  @Transactional(readOnly = true)
  public List<CalibrationRunView> list(UUID courseId) {
    return runs.list(courseId).stream().map(this::markSkillsOutdated).toList();
  }

  /** Avisa que la calibración que rige al curso quedó detrás de sus skills: la
   * evaluación sigue con la foto de la corrida y hay que recalibrar.
   * @param run corrida a marcar
   * @return la corrida, con la marca si corresponde */
  private CalibrationRunView markSkillsOutdated(CalibrationRunView run) {
    if (skillsVersions == null || run.courseId() == null || !"PASSED".equals(run.state())) {
      return run;
    }
    return skillsVersions.isGoverningOutdated(run.id(), run.courseId())
        ? run.withSkillsOutdated(true)
        : run;
  }

}
