package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunTarget;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunView;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationStabilityGroup;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuditRecordPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationReproducibilityPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunManagementPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EffectiveRubricConfigurationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GoldenSetReferencePort;
import ar.edu.utn.frc.tup.piv.llm.application.skill.CalibrationSkillProfileSnapshotService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.security.SecureRandom;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Encola, activa y consulta corridas de calibración de curso. */
@Service
@SuppressWarnings("PMD.CommentSize") // Checkstyle requires complete constructor parameter documentation.
public class CalibrationRunService {
  /** Cantidad mínima de casos que debe tener el golden set para encolar una
   * calibración. */
  private static final int MIN_GOLDEN_SET_CASES = 3;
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

  /** Builds the service with its application ports and snapshot support.
   * @param runsParam calibration runs
   * @param artifactsParam reproducibility artifacts
   * @param auditParam audit port
   * @param jsonParam JSON mapper
   * @param goldenSetsParam golden-set reference port
   * @param rubricsParam effective rubric configuration port
   * @param skillProfileSnapshotsParam skill snapshots */
  public CalibrationRunService(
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

  /** Encola una corrida de calibración para el curso.
   * @param request solicitud de calibración
   * @return corrida encolada */
  @Transactional
  public CalibrationRunView enqueue(EnqueueRequest request) {
    UUID courseId = request.courseId();
    UUID rubricVersionId = request.rubricVersionId();
    UUID goldenSetVersionId = request.goldenSetVersionId();
    UUID modelDeploymentId = request.modelDeploymentId();
    UUID idempotencyKey = request.idempotencyKey();
    CallerIdentity actor = request.actor();
    if (goldenSets != null && goldenSets.countCases(goldenSetVersionId) < MIN_GOLDEN_SET_CASES) {
      throw new IncompleteGoldenSetException("El Golden Set debe tener al menos tres casos");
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
    var created =
        runs.createStability(
            courseId,
            new CalibrationRunTarget(rubricVersionId, goldenSetVersionId, modelDeploymentId),
            idempotencyKey,
            actor.delegatedUserId(),
            List.of(
                (long) random.nextInt(Integer.MAX_VALUE),
                (long) random.nextInt(Integer.MAX_VALUE),
                (long) random.nextInt(Integer.MAX_VALUE)));
    var run = created.getFirst();
    var reproducibilitySnapshot = java.util.Map.of("policyVersion", "v1", "seed", "stored");
    for (var item : created) {
      artifacts.snapshot(item.id(), json.valueToTree(reproducibilitySnapshot), "");
      if (skillProfileSnapshots != null) {
        UUID profileSnapshotId = captureProfile(
            item.id(), courseId, modelDeploymentId, rubricVersionId, goldenSetVersionId, actor);
        runs.bindEffectiveProfile(item.id(), profileSnapshotId);
      }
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
        .orElseThrow(() -> new ResourceNotFoundException("La calibración no existe en el curso"));
  }

  /** @param courseId id del curso/cohorte
   * @return todas las corridas de calibración del curso */
  @Transactional(readOnly = true)
  public List<CalibrationRunView> list(UUID courseId) {
    return runs.list(courseId);
  }

  /** @param courseId id del curso/cohorte
   * @return corridas agrupadas por grupo de estabilidad (misma config,
   *     distinta semilla) */
  @Transactional(readOnly = true)
  public List<CalibrationStabilityGroup> stabilityGroups(UUID courseId) {
    return runs.stabilityGroups(courseId);
  }
}
