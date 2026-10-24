package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialRejectionException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositoryExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositoryLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositorySnapshot;
import java.util.List;

/** Extrae el material de un repositorio antes de indexarlo. La estructura del
 * repositorio no se valida como contrato: la selección de archivos es una
 * política interna de {@code llm-service} y lo excluido queda en el manifiesto
 * con su motivo. */
final class RepositoryMaterialExtractor {

  /** Código de fallo cuando el repositorio no aporta ningún archivo indexable. */
  private static final String QUALITY_CHECK_FAILED = "QUALITY_CHECK_FAILED";

  /** Resuelve y descarga el repositorio. */
  private final RepositoryExtractionPort extraction;

  /** Límites de la extracción. */
  private final RepositoryLimits limits;

  /** @param extractionParam resolución y descarga del repositorio */
  RepositoryMaterialExtractor(RepositoryExtractionPort extractionParam) {
    this(extractionParam, RepositoryLimits.DEFAULTS);
  }

  /** @param extractionParam resolución y descarga del repositorio
   * @param limitsParam límites aplicados a la selección */
  RepositoryMaterialExtractor(
      RepositoryExtractionPort extractionParam, RepositoryLimits limitsParam) {
    this.extraction = extractionParam;
    this.limits = limitsParam;
  }

  /** @param job trabajo REPOSITORY reclamado
   * @return las páginas listas para indexar
   * @throws MaterialRejectionException si el repositorio no tiene contenido indexable */
  List<ExtractedPage> extract(RagIngestionJob job) {
    RepositorySnapshot snapshot = extraction.extract(
        job.url(), job.sourceRef(), job.sourcePath(), limits);
    if (snapshot.pages().isEmpty()) {
      throw new MaterialRejectionException(
          QUALITY_CHECK_FAILED, "El repositorio no tiene archivos indexables");
    }
    return snapshot.pages();
  }
}
