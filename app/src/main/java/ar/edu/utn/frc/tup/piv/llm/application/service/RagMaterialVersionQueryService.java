package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagMaterialVersionRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagVersionAuditPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialVersion;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialVersionState;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Listado de versiones de un material para la UI docente (#3987): las
 * versiones derivadas de #3980 más la última activación de cada una, tomada de
 * la auditoría de #3986. */
@Service
public class RagMaterialVersionQueryService {
  /** Versiones del material con su estado derivado. */
  private final RagMaterialVersionRepository versions;
  /** Auditoría de transiciones, de donde sale la fecha de activación. */
  private final RagVersionAuditPort audit;

  /** @param versionsParam lectura de versiones de material
   * @param auditParam auditoría de transiciones de versión */
  public RagMaterialVersionQueryService(
      RagMaterialVersionRepository versionsParam, RagVersionAuditPort auditParam) {
    this.versions = versionsParam;
    this.audit = auditParam;
  }

  /** @param courseCohortId cohorte propietaria
   * @param contentId material en Tema 02
   * @return las versiones, de la más nueva a la más vieja, con su activación */
  public List<Listing> listVersions(UUID courseCohortId, String contentId) {
    Map<UUID, OffsetDateTime> lastActivation = new HashMap<>();
    for (RagVersionAuditPort.Recorded recorded : audit.findByMaterial(courseCohortId, contentId)) {
      if (recorded.transition().to() == MaterialVersionState.ACTIVE) {
        lastActivation.put(recorded.transition().version().documentId(), recorded.recordedAt());
      }
    }
    return versions.findVersions(courseCohortId, contentId).stream()
        .map(version -> new Listing(version, lastActivation.get(version.documentId())))
        .toList();
  }

  /** @param version versión del material
   * @param activatedAt última activación auditada, o {@code null} */
  public record Listing(MaterialVersion version, OffsetDateTime activatedAt) { }
}
