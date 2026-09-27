package ar.edu.utn.frc.tup.piv.llm.shadow.application;

import ar.edu.utn.frc.tup.piv.llm.shadow.domain.ShadowMetrics;
import ar.edu.utn.frc.tup.piv.llm.shadow.domain.ShadowRun;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistencia del shadow. Es el único destino de escritura del módulo: nada de
 * esto llega al outbox, a Kafka ni a las tablas de calibración/evaluaciones
 * reales. */
public interface ShadowRunStore {
  /** Devuelve la corrida existente si la {@code idempotencyKey} ya se usó.
   * @param run datos de la corrida a crear
   * @return la corrida creada, o la existente si la clave de idempotencia */
  ShadowRun create(NewRun run);

  /** @param courseId curso al que debe pertenecer la corrida
   * @param runId identificador de la corrida
   * @return la corrida, si existe y pertenece a ese curso */
  Optional<ShadowRun> find(UUID courseId, UUID runId);

  /** @param runId identificador de la corrida
   * @return la corrida, sin restricción de curso */
  Optional<ShadowRun> findById(UUID runId);

  /** @param courseId curso cuyas corridas se listan
   * @return las corridas de shadow de ese curso */
  List<ShadowRun> list(UUID courseId);

  /** Reclama la corrida QUEUED más vieja pasándola a RUNNING.
   * @return la corrida reclamada, si había alguna encolada */
  Optional<ShadowRun> claimNextQueued();

  /** @param runId corrida cuyo progreso se actualiza
   * @param progress porcentaje de avance, 0-100 */
  void recordProgress(UUID runId, int progress);

  /** @param runId corrida a la que pertenece el caso
   * @param outcome resultado del caso evaluado */
  void recordCase(UUID runId, ShadowMetrics.CaseOutcome outcome);

  /** @param runId corrida que terminó
   * @param summary resumen agregado de la comparación */
  void complete(UUID runId, ShadowMetrics.Summary summary);

  /** @param runId corrida que falló
   * @param failureCode código del motivo de falla */
  void fail(UUID runId, String failureCode);

  /** La rúbrica de la calibración activa del curso, si tiene una.
   * @param courseId curso a consultar
   * @return la versión de rúbrica de la calibración activa, si existe */
  Optional<UUID> activeRubricVersion(UUID courseId);

  /** Visible = de la plataforma (ya publicada) o del propio curso, en cualquier
   * estado.
   * @param courseId curso desde el que se consulta la visibilidad
   * @param rubricVersionId versión de rúbrica a verificar
   * @return {@code true} si esa versión de rúbrica es visible para el curso */
  boolean rubricVersionVisibleToCourse(UUID courseId, UUID rubricVersionId);

  /** @param courseId curso desde el que se consulta la visibilidad
   * @param goldenSetVersionId versión de golden set a verificar
   * @return {@code true} si esa versión de golden set es visible */
  boolean goldenSetVersionVisibleToCourse(UUID courseId, UUID goldenSetVersionId);

  /** Borra corridas terminadas hace más de {@code days} días (sus casos caen en
   * cascada).
   * @param days antigüedad mínima, en días, de las corridas terminadas a borrar
   * @return la cantidad de corridas borradas */
  int purgeFinishedBefore(int days);

  record NewRun(
      UUID courseId,
      UUID baselineRubricVersionId,
      UUID candidateRubricVersionId,
      ShadowRun.Source source,
      UUID goldenSetVersionId,
      int sampleSize,
      double divergenceThreshold,
      UUID idempotencyKey,
      UUID createdByUserId) { }
}
