package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.MaterialSectionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SectionAvailabilityWindow;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;

/** Guarda la ventana de disponibilidad de cada sección de Cursos (SDD 18), que
 * llega por {@code COURSE_SECTION_AVAILABILITY_CHANGED} y, junto al material,
 * en {@code COURSE_MATERIAL_PUBLISHED}. Con ella las lecturas del RAG dejan
 * fuera el material de secciones que todavía no abrieron o ya cerraron. */
final class SectionAvailabilityRecorder {
  /** Cambio o baja de la ventana de una sección. */
  static final String EVENT_TYPE = "COURSE_SECTION_AVAILABILITY_CHANGED";
  /** Rechazo de un cambio sin los campos obligatorios del contrato. */
  static final String MISSING_FIELDS =
      EVENT_TYPE + " sin course_cohort_id, section_id o changed_at válidos";
  /** Rechazo de un cambio con una ventana que no se puede aplicar. */
  static final String INVALID_WINDOW =
      EVENT_TYPE + " con available_from o available_until inválidos";

  /** Registro de diagnóstico. */
  private static final Logger LOG = LoggerFactory.getLogger(SectionAvailabilityRecorder.class);
  /** Campo del payload con la apertura de la ventana. */
  private static final String FROM_FIELD = "available_from";
  /** Campo del payload con el cierre de la ventana. */
  private static final String UNTIL_FIELD = "available_until";

  /** Dónde se guarda; {@code null} en los constructores de prueba. */
  private final MaterialSectionPort sections;

  /** @param sectionsParam dónde se guarda, o {@code null} para no guardar */
  SectionAvailabilityRecorder(MaterialSectionPort sectionsParam) {
    this.sections = sectionsParam;
  }

  /** Aplica un {@code COURSE_SECTION_AVAILABILITY_CHANGED}: ambos extremos
   * nulos o ausentes quitan la ventana.
   * @param payload nodo `payload` del evento
   * @return el motivo de rechazo, o {@code null} si el evento es válido */
  String changed(JsonNode payload) {
    UUID cohort = uuid(payload, "course_cohort_id");
    UUID section = uuid(payload, "section_id");
    Instant changedAt = instant(payload, "changed_at");
    if (cohort == null || section == null || changedAt == null) {
      return MISSING_FIELDS + " [campos=" + invalidFields(cohort, section, changedAt) + "]";
    }
    SectionAvailabilityWindow window = window(cohort, section, payload, changedAt);
    if (window == null) {
      return INVALID_WINDOW;
    }
    save(window);
    return null;
  }

  /** Toma la ventana que acompaña a un material publicado, con
   * {@code published_at} como marca de tiempo. Sin sección o sin ningún
   * extremo no guarda nada: la baja de una ventana llega solo por su evento.
   * Una ventana inválida se ignora sin frenar la ingesta del material.
   * @param payload nodo `payload` de un {@code COURSE_MATERIAL_PUBLISHED}
   * @param courseCohortId cohorte ya validada */
  void published(JsonNode payload, String courseCohortId) {
    UUID section = uuid(payload, "course_section_id");
    Instant publishedAt = instant(payload, "published_at");
    if (sections == null || section == null || publishedAt == null
        || !payload.hasNonNull(FROM_FIELD) && !payload.hasNonNull(UNTIL_FIELD)) {
      return;
    }
    SectionAvailabilityWindow window =
        window(UUID.fromString(courseCohortId), section, payload, publishedAt);
    if (window == null) {
      LOG.warn("Ventana de disponibilidad inválida en el material, se ignora [sectionId={}]", section);
      return;
    }
    try {
      save(window);
    } catch (DataAccessException storeFailure) {
      // La ventana es accesoria: el material se ingesta igual y la ventana
      // llega luego por su evento. Se loguea la clase, nunca el mensaje.
      LOG.warn("No se pudo guardar la ventana de disponibilidad del material, se ingesta igual"
          + " [sectionId={}, causa={}]", section, storeFailure.getClass().getSimpleName());
    }
  }

  /** Nombres, nunca valores, de los campos obligatorios que faltan o no son válidos.
   * @param cohort cohorte leída, o {@code null} si falta o no es válida
   * @param section sección leída, o {@code null} si falta o no es válida
   * @param changedAt instante leído, o {@code null} si falta o no es válido
   * @return los nombres de los campos inválidos, separados por coma */
  private static String invalidFields(UUID cohort, UUID section, Instant changedAt) {
    StringBuilder names = new StringBuilder();
    appendIf(cohort == null, names, "course_cohort_id");
    appendIf(section == null, names, "section_id");
    appendIf(changedAt == null, names, "changed_at");
    return names.toString();
  }

  private static void appendIf(boolean invalid, StringBuilder names, String field) {
    if (invalid) {
      names.append(names.isEmpty() ? "" : ",").append(field);
    }
  }

  private void save(SectionAvailabilityWindow window) {
    if (sections == null) {
      return;
    }
    if (sections.saveAvailability(window)) {
      LOG.info("Ventana de disponibilidad actualizada [courseCohortId={}, sectionId={}]",
          window.courseCohortId(), window.sectionId());
    } else {
      LOG.info("Ventana de disponibilidad sin cambios o más vieja que la guardada"
          + " [courseCohortId={}, sectionId={}]", window.courseCohortId(), window.sectionId());
    }
  }

  private static SectionAvailabilityWindow window(
      UUID cohort, UUID section, JsonNode payload, Instant changedAt) {
    Instant from = instant(payload, FROM_FIELD);
    Instant until = instant(payload, UNTIL_FIELD);
    if (from == null && payload.hasNonNull(FROM_FIELD)
        || until == null && payload.hasNonNull(UNTIL_FIELD)) {
      return null;
    }
    try {
      return new SectionAvailabilityWindow(cohort, section, from, until, changedAt);
    } catch (IllegalArgumentException emptyWindow) {
      LOG.debug("Ventana de disponibilidad vacía o invertida [sectionId={}]", section);
      return null;
    }
  }

  private static UUID uuid(JsonNode payload, String field) {
    if (!payload.hasNonNull(field)) {
      return null;
    }
    try {
      return UUID.fromString(payload.get(field).asText());
    } catch (IllegalArgumentException notUuid) {
      LOG.debug("Campo {} no es un UUID válido", field);
      return null;
    }
  }

  /** @param payload nodo `payload` del evento
   * @param field campo con un instante UTC terminado en Z
   * @return el instante, o {@code null} si falta o no cumple el contrato */
  private static Instant instant(JsonNode payload, String field) {
    if (!payload.hasNonNull(field)) {
      return null;
    }
    String value = payload.get(field).asText();
    if (!value.endsWith("Z")) {
      return null;
    }
    try {
      return Instant.parse(value);
    } catch (DateTimeParseException notIso) {
      LOG.debug("Campo {} no es un instante ISO-8601 válido", field);
      return null;
    }
  }
}
