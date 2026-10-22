package ar.edu.utn.frc.tup.piv.llm.shadow.application;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ShadowRunAuditPort;
import ar.edu.utn.frc.tup.piv.llm.shadow.domain.ShadowRun;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Casos de uso de E-31: pedir y consultar corridas de shadow. Solo encola; la
 * ejecución la hace {@link ShadowRunWorker} fuera del camino de cualquier
 * request. */
@Service
public class ShadowRunService {
  /** Campo del golden set en los errores de validación. */
  private static final String GOLDEN_SET_FIELD = "goldenSetVersionId";
  /** Persistencia de corridas de shadow. */
  private final ShadowRunStore store;
  /** Destino del registro de auditoría al encolar una corrida. */
  private final ShadowRunAuditPort audit;
  /** Tamaño de muestra máximo permitido para una corrida. */
  private final int maxSampleSize;
  /** Umbral de divergencia por defecto cuando el pedido no especifica uno. */
  private final double defaultThreshold;

  /** @param storeParam persistencia de corridas de shadow
   * @param auditParam destino del registro de auditoría
   * @param maxSampleSizeParam tamaño de muestra máximo permitido
   * @param defaultThresholdParam umbral de divergencia por defecto */
  public ShadowRunService(
      ShadowRunStore storeParam,
      ShadowRunAuditPort auditParam,
      @Value("${llm.shadow.max-sample-size:100}") int maxSampleSizeParam,
      @Value("${llm.shadow.divergence-threshold:10}") double defaultThresholdParam) {
    this.store = storeParam;
    this.audit = auditParam;
    this.maxSampleSize = maxSampleSizeParam;
    this.defaultThreshold = defaultThresholdParam;
  }

  public record Command(
      UUID candidateRubricVersionId,
      ShadowRun.Source source,
      UUID goldenSetVersionId,
      Integer sampleSize,
      Double divergenceThreshold) { }

  /** @param courseId curso sobre el que se corre el shadow
   * @param command datos del pedido de corrida
   * @param idempotencyKey clave de idempotencia del pedido
   * @param actor identidad de quien pide la corrida
   * @return la corrida encolada, o la existente */
  @Transactional
  public ShadowRun enqueue(
      UUID courseId, Command command, UUID idempotencyKey, CallerIdentity actor) {
    validateCommand(command);
    int size = command.sampleSize() == null ? maxSampleSize : command.sampleSize();
    if (size < 1 || size > maxSampleSize) {
      throw CatalogCodes.unprocessable(
          "sampleSize debe estar entre 1 y " + maxSampleSize,
          "sampleSize", CatalogCodes.VALIDATION_OUT_OF_RANGE, Map.of("min", 1, "max", maxSampleSize));
    }
    double threshold =
        command.divergenceThreshold() == null ? defaultThreshold : command.divergenceThreshold();
    if (threshold <= 0) {
      throw CatalogCodes.unprocessable(
          "divergenceThreshold debe ser mayor que 0",
          "divergenceThreshold", CatalogCodes.VALIDATION_OUT_OF_RANGE, Map.of("min", 0));
    }
    UUID baseline = activeBaselineOf(courseId);
    validateAgainstCourse(courseId, command, baseline);
    var run =
        store.create(
            new ShadowRunStore.NewRun(
                courseId,
                baseline,
                command.candidateRubricVersionId(),
                command.source(),
                command.goldenSetVersionId(),
                size,
                threshold,
                idempotencyKey,
                actor.delegatedUserId()));
    audit.record(
        "shadow.queued",
        "shadow-run",
        run.id(),
        actor,
        "{\"courseId\":\""
            + courseId
            + "\",\"candidateRubricVersionId\":\""
            + command.candidateRubricVersionId()
            + "\",\"source\":\""
            + command.source()
            + "\"}");
    return run;
  }

  /** Valida los campos obligatorios y la coherencia de {@code source}/{@code
   * goldenSetVersionId} del comando.
   * @param command comando a validar */
  private void validateCommand(Command command) {
    if (command.candidateRubricVersionId() == null || command.source() == null) {
      List<Map<String, Object>> missing = new ArrayList<>();
      if (command.candidateRubricVersionId() == null) {
        missing.add(CatalogCodes.fieldError(
            "candidateRubricVersionId", CatalogCodes.VALIDATION_REQUIRED, Map.of()));
      }
      if (command.source() == null) {
        missing.add(CatalogCodes.fieldError("source", CatalogCodes.VALIDATION_REQUIRED, Map.of()));
      }
      throw CatalogCodes.unprocessable("candidateRubricVersionId y source son obligatorios", missing);
    }
    if (command.source() == ShadowRun.Source.GOLDEN_SET && command.goldenSetVersionId() == null) {
      throw CatalogCodes.unprocessable(
          "Con source GOLDEN_SET hay que indicar goldenSetVersionId",
          GOLDEN_SET_FIELD, CatalogCodes.VALIDATION_REQUIRED, Map.of());
    }
    if (command.source() != ShadowRun.Source.GOLDEN_SET && command.goldenSetVersionId() != null) {
      throw CatalogCodes.unprocessable(
          "goldenSetVersionId solo aplica a la fuente GOLDEN_SET",
          GOLDEN_SET_FIELD, CatalogCodes.VALIDATION_INVALID_VALUE, Map.of());
    }
  }

  /** @param courseId curso propietario de la calibración activa
   * @return la versión de rúbrica baseline del curso
   * @throws CodedException si el curso no tiene una calibración activa (409) */
  private UUID activeBaselineOf(UUID courseId) {
    return store
        .activeRubricVersion(courseId)
        .orElseThrow(
            () ->
                new CodedException(
                    CatalogCodes.LLM_SHADOW_NO_ACTIVE_CALIBRATION,
                    "El curso no tiene una calibración activa: no hay rúbrica baseline contra"
                        + " la que comparar"));
  }

  /** Valida que la rúbrica candidata y el golden set (si aplica) existan en el
   * curso y que la candidata sea distinta de la baseline.
   * @param courseId curso al que debe pertenecer todo lo referenciado
   * @param command comando con la rúbrica candidata y el golden set
   * @param baseline versión de rúbrica baseline del curso */
  private void validateAgainstCourse(UUID courseId, Command command, UUID baseline) {
    if (baseline.equals(command.candidateRubricVersionId())) {
      throw new CodedException(
          CatalogCodes.LLM_SHADOW_CANDIDATE_IS_ACTIVE,
          "La rúbrica candidata es la misma que la activa del curso");
    }
    if (!store.rubricVersionVisibleToCourse(courseId, command.candidateRubricVersionId())) {
      throw new ResourceNotFoundException("La rúbrica candidata no existe en el curso");
    }
    if (command.source() == ShadowRun.Source.GOLDEN_SET
        && !store.goldenSetVersionVisibleToCourse(courseId, command.goldenSetVersionId())) {
      throw new ResourceNotFoundException("El golden set no existe en el curso");
    }
  }

  /** @param courseId curso al que debe pertenecer la corrida
   * @param runId identificador de la corrida
   * @return la corrida
   * @throws ResourceNotFoundException si la corrida no existe en ese curso */
  @Transactional(readOnly = true)
  public ShadowRun get(UUID courseId, UUID runId) {
    return store
        .find(courseId, runId)
        .orElseThrow(
            () -> new ResourceNotFoundException("La corrida de shadow no existe en el curso"));
  }

  /** @param courseId curso cuyas corridas se listan
   * @return las corridas de shadow de ese curso */
  @Transactional(readOnly = true)
  public List<ShadowRun> list(UUID courseId) {
    return store.list(courseId);
  }
}
