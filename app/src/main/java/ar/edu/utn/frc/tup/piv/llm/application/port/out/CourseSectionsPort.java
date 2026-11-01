package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.PublicSections;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Estructura de secciones de una cohorte en Cursos, leída como servicio. */
public interface CourseSectionsPort {
  /** @param courseCohortId cohorte
   * @return secciones activas (también las ocultas) y la restricción propia de
   *     cada sección que tenga una
   * @throws RuntimeException si Cursos no responde o rechaza al servicio */
  Structure structure(UUID courseCohortId);

  /** @param courseCohortId cohorte
   * @return secciones activas (también las ocultas) de la cohorte
   * @throws RuntimeException si Cursos no responde o rechaza al servicio */
  default List<PublicSections.Section> sections(UUID courseCohortId) {
    return structure(courseCohortId).sections();
  }

  /** @param courseCohortId cohorte
   * @param sectionIds secciones a leer
   * @return sección de cada material (id de Cursos) de esas secciones */
  Map<String, UUID> materialSections(UUID courseCohortId, List<UUID> sectionIds);

  /** @param sections secciones activas de la cohorte
   * @param restrictions restricción propia de cada sección que tenga una */
  record Structure(
      List<PublicSections.Section> sections, Map<UUID, PublicSections.Restriction> restrictions) {
    /** Copia defensiva. */
    public Structure {
      sections = List.copyOf(sections);
      restrictions = Map.copyOf(restrictions);
    }
  }
}
