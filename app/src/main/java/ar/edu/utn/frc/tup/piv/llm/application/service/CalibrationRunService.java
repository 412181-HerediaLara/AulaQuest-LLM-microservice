package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationReproducibilityRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseGoldenSetRepository;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.security.SecureRandom;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Encola, activa y consulta corridas de calibración de curso. */
@Service
public class CalibrationRunService {
  /** Cantidad mínima de casos que debe tener el golden set para encolar una
   * calibración. */
  private static final int MIN_GOLDEN_SET_CASES = 3;
  /** Repositorio de corridas de calibración. */
  private final CalibrationRunRepository runs;
  /** Repositorio de artefactos de reproducibilidad (snapshot de settings por
   * corrida). */
  private final CalibrationReproducibilityRepository artifacts;
  /** Registro de auditoría del encolado de corridas. */
  private final AuditRepository audit;
  /** Mapper Jackson usado para serializar el snapshot de reproducibilidad. */
  private final ObjectMapper json;
  /** Repositorio del golden set, para validar que tenga casos suficientes antes
   * de encolar. */
  private final CourseGoldenSetRepository goldenSets;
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

  /** @param runsParam repositorio de corridas de calibración
   * @param artifactsParam repositorio de artefactos de reproducibilidad
   * @param auditParam registro de auditoría
   * @param jsonParam mapper Jackson para el snapshot de reproducibilidad
   * @param goldenSetsParam repositorio del golden set */
  @Autowired
  public CalibrationRunService(
      CalibrationRunRepository runsParam,
      CalibrationReproducibilityRepository artifactsParam,
      AuditRepository auditParam,
      ObjectMapper jsonParam,
      CourseGoldenSetRepository goldenSetsParam) {
    this.runs = runsParam;
    this.artifacts = artifactsParam;
    this.audit = auditParam;
    this.json = jsonParam;
    this.goldenSets = goldenSetsParam;
  }

  /** Constructor de conveniencia sin validación de golden set (para tests).
   * @param runsParam repositorio de corridas de calibración
   * @param artifactsParam repositorio de artefactos de reproducibilidad
   * @param auditParam registro de auditoría
   * @param jsonParam mapper Jackson para el snapshot de reproducibilidad */
  public CalibrationRunService(
      CalibrationRunRepository runsParam,
      CalibrationReproducibilityRepository artifactsParam,
      AuditRepository auditParam,
      ObjectMapper jsonParam) {
    this(runsParam, artifactsParam, auditParam, jsonParam, null);
  }

  /** Test/backwards-compatible constructor. Spring uses the ObjectMapper-aware
   * constructor.
   * @param runsParam repositorio de corridas de calibración
   * @param artifactsParam repositorio de artefactos de reproducibilidad
   * @param auditParam registro de auditoría */
  public CalibrationRunService(
      CalibrationRunRepository runsParam,
      CalibrationReproducibilityRepository artifactsParam,
      AuditRepository auditParam) {
    this(runsParam, artifactsParam, auditParam, new ObjectMapper(), null);
  }

  /** Encola una corrida de calibración para el curso.
   * @param request solicitud de calibración
   * @return corrida encolada */
  @Transactional
  public CalibrationRunRepository.Run enqueue(EnqueueRequest request) {
    UUID courseId = request.courseId();
    UUID rubricVersionId = request.rubricVersionId();
    UUID goldenSetVersionId = request.goldenSetVersionId();
    UUID modelDeploymentId = request.modelDeploymentId();
    UUID idempotencyKey = request.idempotencyKey();
    CallerIdentity actor = request.actor();
    if (goldenSets != null && goldenSets.countCases(goldenSetVersionId) < MIN_GOLDEN_SET_CASES) {
      throw new IncompleteGoldenSetException("El Golden Set debe tener al menos tres casos");
    }
    // Provider SDKs accept a 32-bit seed (Gemini converts it to int
    // internally). Persist only that portable range so a calibration
    // never fails before its first invocation.
    var created =
        runs.createStability(
            courseId,
            new CalibrationRunRepository.CalibrationTarget(
                rubricVersionId, goldenSetVersionId, modelDeploymentId),
            idempotencyKey,
            actor.delegatedUserId(),
            List.of(
                (long) random.nextInt(Integer.MAX_VALUE),
                (long) random.nextInt(Integer.MAX_VALUE),
                (long) random.nextInt(Integer.MAX_VALUE)));
    var run = created.getFirst();
    for (var item : created) {
      artifacts.snapshot(
          item.id(),
          json.valueToTree(
              java.util.Map.of(
                  "policyVersion", "v1", "seed", item.id().equals(run.id()) ? "stored" : "stored")),
          "");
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

  /** @param courseId id del curso/cohorte
   * @param runId id de la corrida de calibración
   * @return la corrida solicitada
   * @throws ResourceNotFoundException si la corrida no existe en ese curso */
  @Transactional(readOnly = true)
  public CalibrationRunRepository.Run get(UUID courseId, UUID runId) {
    return runs.find(courseId, runId)
        .orElseThrow(() -> new ResourceNotFoundException("La calibración no existe en el curso"));
  }

  /** @param courseId id del curso/cohorte
   * @return todas las corridas de calibración del curso */
  @Transactional(readOnly = true)
  public List<CalibrationRunRepository.Run> list(UUID courseId) {
    return runs.list(courseId);
  }

  /** @param courseId id del curso/cohorte
   * @return corridas agrupadas por grupo de estabilidad (misma config,
   *     distinta semilla) */
  @Transactional(readOnly = true)
  public List<CalibrationRunRepository.StabilityGroup> stabilityGroups(UUID courseId) {
    return runs.stabilityGroups(courseId);
  }
}
