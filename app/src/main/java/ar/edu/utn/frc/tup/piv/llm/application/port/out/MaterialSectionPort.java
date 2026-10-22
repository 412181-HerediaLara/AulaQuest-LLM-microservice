package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Sección de Cursos de cada material (V180), para que el agente cite solo
 * material de secciones abiertas para todo el curso. */
public interface MaterialSectionPort {
  /** Guarda la sección que informó Cursos; la última publicación manda.
   * @param courseCohortId cohorte del material
   * @param contentId material de Cursos
   * @param courseSectionId sección, o {@code null} si es de la cohorte */
  void put(UUID courseCohortId, String contentId, UUID courseSectionId);

  /** Documentos activos de la cohorte que se pueden citar en público: los
   * subidos directo a llm y los de un material sin sección o con su sección
   * entre las abiertas. Un material sin sección conocida queda afuera.
   * @param courseCohortId cohorte
   * @param openSections secciones abiertas para todo el curso
   * @return ids de los documentos citables */
  Set<UUID> publicDocuments(UUID courseCohortId, Set<UUID> openSections);

  /** @param courseCohortId cohorte
   * @return materiales con un enlace activo y sin sección conocida */
  List<String> materialsWithoutSection(UUID courseCohortId);

  /** @return cohortes con algún material sin sección conocida */
  List<UUID> cohortsWithUnknownSections();
}
