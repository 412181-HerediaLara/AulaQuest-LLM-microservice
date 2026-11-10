package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.BaseGoldenSetVersion;
import java.util.List;
import java.util.UUID;

/** Golden Set de un curso desde la UI del docente: la base a copiar y
 * quitar casos de un borrador. */
public interface CourseGoldenSetMaintenancePort {
  /** @param courseId curso que copia
   * @return versiones publicadas del Golden Set base de la organización del curso */
  List<BaseGoldenSetVersion> listPublishedPlatformVersions(UUID courseId);

  /** @param courseId curso propietario
   * @param versionId versión en borrador
   * @param caseId caso a quitar
   * @return si se quitó: el caso es de un borrador del curso */
  boolean deleteDraftCase(UUID courseId, UUID versionId, UUID caseId);

  /** Prepara un borrador recién creado para un pack (valida contra sus claves).
   * @param courseId curso propietario
   * @param versionId borrador de golden set
   * @param rubricVersionId pack para el que se prepara
   * @param dimensionKeys claves del pack
   * @return si el borrador era del curso y seguía en borrador */
  boolean prepareDraft(UUID courseId, UUID versionId, UUID rubricVersionId, List<String> dimensionKeys);
}
