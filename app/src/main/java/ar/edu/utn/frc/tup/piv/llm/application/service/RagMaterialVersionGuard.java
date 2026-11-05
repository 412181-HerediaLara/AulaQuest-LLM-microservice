package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagMaterialDocumentPort;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Guardián de versión monotónica para eventos Kafka de material (WU-3).
 * Descarta publicaciones y retiros obsoletos o desordenados.
 */
@Component
public class RagMaterialVersionGuard {
  /** Logger de esta clase. */
  private static final Logger LOG = LoggerFactory.getLogger(RagMaterialVersionGuard.class);

  /** Puerto de acceso a documentos RAG. */
  private final RagMaterialDocumentPort documents;

  /** @param documentsParam acceso a documentos RAG */
  @Autowired
  public RagMaterialVersionGuard(RagMaterialDocumentPort documentsParam) {
    this.documents = documentsParam;
  }

  /**
   * @param cohort cohorte propietaria
   * @param materialId identificador del material
   * @param incomingVersion versión que intenta publicarse
   * @return {@code true} si debe descartarse por obsoleta
   */
  public boolean isPublicationOutdated(UUID cohort, String materialId, int incomingVersion) {
    if (documents == null || cohort == null || materialId == null) {
      return false;
    }
    Optional<Integer> activeOpt = documents.ownedActiveVersion(cohort, materialId);
    if (activeOpt.isPresent()) {
      int active = activeOpt.get();
      if (incomingVersion <= active) {
        LOG.warn(
            "Descartando COURSE_MATERIAL_PUBLISHED desordenado para material {} versión {}"
                + " (versión activa: {})",
            materialId,
            incomingVersion,
            active);
        return true;
      }
    }
    return false;
  }

  /**
   * @param cohort cohorte propietaria
   * @param materialId identificador del material
   * @param incomingVersion versión indicada en el retiro
   * @return {@code true} si debe descartarse por obsoleta
   */
  public boolean isRetirementOutdated(UUID cohort, String materialId, int incomingVersion) {
    if (documents == null || cohort == null || materialId == null) {
      return false;
    }
    Optional<Integer> activeOpt = documents.ownedActiveVersion(cohort, materialId);
    if (activeOpt.isPresent()) {
      int active = activeOpt.get();
      if (incomingVersion < active) {
        LOG.warn(
            "Descartando COURSE_MATERIAL_RETIRED desordenado para material {} versión {}"
                + " (versión activa protegida: {})",
            materialId,
            incomingVersion,
            active);
        return true;
      }
    }
    return false;
  }
}
