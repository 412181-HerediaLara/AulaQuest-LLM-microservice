package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.service.TutorSectionAvailability;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Predicado SQL único que deja fuera de las lecturas del RAG el material de
 * secciones fuera de su ventana (SDD 18). Lee {@code llm.rag_section_availability}
 * y compara contra {@code now()} en cada consulta, sin job, caché ni Cursos.
 * Supone que la consulta nombra {@code d} a {@code llm.rag_documents}. Apagado
 * no agrega nada. */
@Component
public class SectionAvailabilityFilter {

  /** La sección del material {@code s}, o su unidad, está fuera de ventana:
   * todavía no abrió o ya cerró. Un extremo nulo no limita. */
  private static final String OUT_OF_WINDOW =
      "exists (select 1 from llm.rag_section_availability a"
          + " where a.course_cohort_id = s.course_cohort_id"
          + " and a.course_section_id in (s.course_section_id, s.unit_section_id)"
          + " and (now() < a.available_from or now() >= a.available_until))";

  /** Enlace activo del documento {@code d} a la ubicación de su material; la
   * unión con {@code s} la decide quien lo usa. */
  private static final String LINK_PLACEMENT =
      " llm.rag_material_sections s on s.course_cohort_id = l.course_cohort_id"
          + " and s.content_id = l.content_id where l.document_id = d.id and l.active = true";

  /** Documento {@code d} cuyas secciones conocidas están todas fuera de
   * ventana, con la misma regla que el cierre por alumno: algún enlace activo
   * cerrado y ninguno abierto, o sin enlaces y con su material cerrado. Un
   * material sin sección conocida cuenta como abierto. */
  private static final String CLOSED_DOCUMENT =
      "(exists (select 1 from llm.rag_material_documents l join" + LINK_PLACEMENT
          + " and " + OUT_OF_WINDOW + ")"
          + " and not exists (select 1 from llm.rag_material_documents l left join" + LINK_PLACEMENT
          + " and not " + OUT_OF_WINDOW + "))"
          + " or (not exists (select 1 from llm.rag_material_documents k where k.document_id = d.id)"
          + " and exists (select 1 from llm.rag_material_sections s"
          + " where s.course_cohort_id = d.course_cohort_id and s.content_id = d.content_id"
          + " and " + OUT_OF_WINDOW + "))";

  /** Si el corte por ventana está encendido. */
  private final boolean enabled;

  /** @param enabledParam si se excluye el material de secciones fuera de ventana */
  public SectionAvailabilityFilter(
      @Value("${" + TutorSectionAvailability.PROPERTY + ":false}") boolean enabledParam) {
    this.enabled = enabledParam;
  }

  /** @return un filtro apagado, para quien arma un adaptador sin el corte */
  public static SectionAvailabilityFilter disabled() {
    return new SectionAvailabilityFilter(false);
  }

  /** @return condición a sumar a un {@code where} sobre {@code d} para dejar
   *     solo documentos dentro de ventana; vacía si está apagado */
  public String andOpen() {
    return enabled ? " and not (" + CLOSED_DOCUMENT + ")" : "";
  }

  /** @return alternativa a sumar a una condición que elige documentos cerrados
   *     de {@code d}; vacía si está apagado */
  public String orClosed() {
    return enabled ? " or (" + CLOSED_DOCUMENT + ")" : "";
  }
}
