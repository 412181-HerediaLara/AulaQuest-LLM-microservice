package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialPlacement;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SectionAvailabilityWindow;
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

  /** Guarda la ubicación que informó Cursos (HU 11990): sección, unidad y orden
   * se reemplazan juntos; una unidad u orden nulo borra el que había.
   * @param courseCohortId cohorte del material
   * @param contentId material de Cursos
   * @param placement sección, unidad y orden de la unidad */
  void putPlacement(UUID courseCohortId, String contentId, MaterialPlacement placement);

  /** Guarda la ventana de disponibilidad de una sección (SDD 18) si el cambio
   * es más nuevo que el guardado. Sin ningún extremo la sección queda abierta
   * y conserva el instante, para descartar eventos más viejos.
   * @param window ventana que informó Cursos
   * @return si cambió lo guardado; {@code false} si el evento llegó viejo */
  boolean saveAvailability(SectionAvailabilityWindow window);

  /** Siembra la ventana que trae un material publicado (SDD 18): solo se
   * guarda si la sección no tiene ninguna, y queda más vieja que cualquier
   * cambio, para que el próximo {@code COURSE_SECTION_AVAILABILITY_CHANGED}
   * la reemplace. {@code window.changedAt()} se ignora: {@code published_at}
   * no es el reloj de los cambios de ventana.
   * @param window ventana que trajo el material
   * @return si se guardó; {@code false} si la sección ya tenía ventana */
  boolean seedAvailability(SectionAvailabilityWindow window);

  /** Documentos activos de la cohorte que se pueden citar en público: los
   * subidos directo a llm y los de un material sin sección o con su sección
   * entre las abiertas. Un material sin sección conocida queda afuera.
   * @param courseCohortId cohorte
   * @param openSections secciones abiertas para todo el curso
   * @return ids de los documentos citables */
  Set<UUID> publicDocuments(UUID courseCohortId, Set<UUID> openSections);

  // Material de Cursos con sección conocida, de la cohorte (sin sección) o de
  // una de las secciones dadas. Lo subido directo a llm, que el alumno no ve
  // en el curso, y el material sin sección conocida quedan afuera.
  /** @param courseCohortId cohorte
   * @param availableSections secciones disponibles para el alumno
   * @return ids de los documentos activos que el alumno puede consultar */
  Set<UUID> studentDocuments(UUID courseCohortId, Set<UUID> availableSections);

  /** Documentos activos sin enlaces y sin sección conocida fuera de las dadas, o
   * con un enlace activo a un material sin sección o con su sección entre ellas.
   * @param courseCohortId cohorte
   * @param sections secciones dentro del alcance
   * @return ids de los documentos permitidos */
  Set<UUID> unitScopeDocuments(UUID courseCohortId, Set<UUID> sections);

  /** Documentos activos que solo están en secciones conocidas no disponibles.
   * Sin sección conocida, subidos a llm o con otra sección abierta no cuentan.
   * @param courseCohortId cohorte
   * @param availableSections secciones disponibles según Cursos
   * @return ids de los documentos que no deben usarse */
  Set<UUID> closedDocuments(UUID courseCohortId, Set<UUID> availableSections);

  /** Sección asociada a un documento activo; puede ser nula para material general.
   * @param documentId identificador del documento
   * @param sectionId sección de Cursos, o {@code null} */
  record DocumentSection(UUID documentId, UUID sectionId) { }

  /** Consulta los vínculos de sección de los documentos activos de la cohorte.
   * @param courseCohortId cohorte consultada
   * @return vínculos de documentos y secciones */
  List<DocumentSection> documentSections(UUID courseCohortId);

  /** @param courseCohortId cohorte
   * @return materiales con un enlace activo y sin sección conocida */
  List<String> materialsWithoutSection(UUID courseCohortId);

  /** @return cohortes con algún material sin sección conocida */
  List<UUID> cohortsWithUnknownSections();
}
