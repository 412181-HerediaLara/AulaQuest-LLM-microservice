package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.BaseGoldenSetVersion;
import java.util.List;
import java.util.UUID;

/** Mantenimiento del Golden Set de un curso desde la UI del docente: elegir la base a copiar y
 * quitar casos de un borrador. */
public interface CourseGoldenSetMaintenancePort {
  /** @return versiones publicadas del Golden Set base de la plataforma */
  List<BaseGoldenSetVersion> listPublishedPlatformVersions();

  /** @param courseId curso propietario
   * @param versionId versión en borrador
   * @param caseId caso a quitar
   * @return si se quitó: el caso es de un borrador del curso */
  boolean deleteDraftCase(UUID courseId, UUID versionId, UUID caseId);
}
