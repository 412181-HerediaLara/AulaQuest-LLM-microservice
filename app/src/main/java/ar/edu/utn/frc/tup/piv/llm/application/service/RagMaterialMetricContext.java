package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import java.util.Optional;

/**
 * Identidad acotada de una ingesta por referencia para las métricas de detalle.
 * No se construye para trabajos legacy, que no tienen un descriptor de material
 * del contrato con Cursos.
 *
 * @param materialId identificador del material
 * @param version versión del material
 */
public record RagMaterialMetricContext(String materialId, int version) {

  /** Obtiene el contexto solo de trabajos por referencia válidos.
   * @param job trabajo de ingesta
   * @return contexto de métricas, o vacío para trabajos legacy o incompletos */
  public static Optional<RagMaterialMetricContext> from(RagIngestionJob job) {
    if (job == null
        || job.source().mediaType() == null
        || job.source().mediaType().isBlank()
        || job.contentId() == null
        || job.contentId().isBlank()
        || job.version() < 1) {
      return Optional.empty();
    }
    return Optional.of(new RagMaterialMetricContext(job.contentId(), job.version()));
  }
}
