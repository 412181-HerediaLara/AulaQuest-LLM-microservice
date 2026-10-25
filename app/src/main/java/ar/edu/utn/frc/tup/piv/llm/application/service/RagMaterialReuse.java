package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagMaterialDocumentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagMaterialDocumentPort.MaterialMetadata;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagMaterialIndexerQueuePort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import java.util.Optional;
import java.util.UUID;

/** Reutiliza versiones existentes únicamente dentro de la transacción del claim. */
final class RagMaterialReuse {
  /** Documentos y enlaces del material. */
  private final RagMaterialDocumentPort documents;
  /** Ownership del trabajo. */
  private final RagMaterialIndexerQueuePort ingestionJobs;

  /** @param documentsParam documentos
   * @param ingestionJobsParam ownership */
  RagMaterialReuse(RagMaterialDocumentPort documentsParam, RagMaterialIndexerQueuePort ingestionJobsParam) {
    documents = documentsParam;
    ingestionJobs = ingestionJobsParam;
  }

  /** @param job trabajo reclamado
   * @param contentHash huella de contenido
   * @param metadata metadata del material
   * @return versión reutilizada o null si requiere indexación */
  RagMaterialIndexer.Indexed find(RagIngestionJob job, String contentHash, MaterialMetadata metadata) {
    UUID courseCohortId = job.courseCohortId();
    String contentId = job.contentId();
    int version = job.version();
    if (!ingestionJobs.lockClaim(job)) {
      throw new RagMaterialIndexer.MaterialRemovedException(contentId);
    }
    documents.lockContent(courseCohortId, contentHash);
    Optional<Integer> activeVersion = documents.activeVersion(courseCohortId, contentId);
    if (activeVersion.filter(indexed -> indexed >= version).isPresent()) {
      RagDocument active = documents.findActiveByContent(courseCohortId, contentId).get(0);
      documents.linkMaterial(courseCohortId, contentId, active.id(), true, metadata);
      return new RagMaterialIndexer.Indexed(active, active.version());
    }
    Optional<RagDocument> existing = contentHash == null ? Optional.empty()
        : documents.findNotRetiredByCourseAndHash(courseCohortId, contentHash);
    if (existing.isPresent()) {
      documents.switchActiveDocument(courseCohortId, contentId, existing.get().id(), metadata);
      return new RagMaterialIndexer.Indexed(existing.get(), version);
    }
    return null;
  }

}
