package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.CourseGoldenSetVersion;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.CourseGoldenSetView;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetCaseInput;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetCaseSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetDetail;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Golden set institucional (alcance PLATFORM, sin curso dueño): el que calibra
 * el perfil institucional y el que los cursos copian como base. */
public interface PlatformGoldenSetPort {
  /** @return las versiones institucionales con sus casos, por nombre y versión */
  List<CourseGoldenSetView> list();

  /** @param name nombre de la familia
   * @param actorId admin que la crea
   * @return el primer borrador de la familia nueva; vacío si ya hay un golden set
   *     institucional vigente con ese nombre */
  Optional<CourseGoldenSetVersion> createDraft(String name, UUID actorId);

  /** @param versionId versión institucional
   * @return la versión con el detalle de sus casos, si existe */
  Optional<GoldenSetDetail> findDetail(UUID versionId);

  /** @param versionId versión institucional
   * @return cuántos casos tiene */
  int countCases(UUID versionId);

  /** @param versionId versión institucional
   * @return la cabecera de la versión, si existe */
  Optional<CourseGoldenSetVersion> findVersion(UUID versionId);

  /** @param versionId borrador institucional
   * @param input caso a agregar
   * @return el caso agregado; vacío si la versión no es un borrador institucional */
  Optional<GoldenSetCaseSummary> addDraftCase(UUID versionId, GoldenSetCaseInput input);

  /** @param versionId borrador institucional
   * @param caseId caso del borrador
   * @param input contenido nuevo del caso
   * @return el caso actualizado; vacío si no está en un borrador institucional */
  Optional<GoldenSetCaseSummary> updateDraftCase(UUID versionId, UUID caseId, GoldenSetCaseInput input);

  /** @param versionId borrador institucional
   * @param caseId caso a quitar
   * @return si se quitó */
  boolean deleteDraftCase(UUID versionId, UUID caseId);

  /** @param versionId borrador institucional
   * @return si se publicó */
  boolean publishDraft(UUID versionId);

  /** @param publishedVersionId versión publicada de la que se parte
   * @param actorId admin que crea el borrador
   * @return el borrador nuevo con los casos copiados; vacío si la base no está
   *     publicada */
  Optional<CourseGoldenSetVersion> createNextDraft(UUID publishedVersionId, UUID actorId);

  /** @param versionId borrador a borrar
   * @param actorId admin que lo borra
   * @return si se borró: era un borrador que ninguna corrida usó */
  boolean softDeleteUnusedDraft(UUID versionId, UUID actorId);

  /** @param versionId borrador institucional
   * @param rubricVersionId plantilla para la que se preparan los casos
   * @param dimensionKeys claves de la plantilla
   * @return si se preparó: era un borrador institucional */
  boolean prepareDraft(UUID versionId, UUID rubricVersionId, List<String> dimensionKeys);
}
