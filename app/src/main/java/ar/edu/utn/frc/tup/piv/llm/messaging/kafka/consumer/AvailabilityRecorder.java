package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.MaterialSectionPort;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Guarda la ventana de disponibilidad de cada sección de Cursos (V259, SDD 18),
 * ya sea que venga en {@code COURSE_MATERIAL_PUBLISHED} o en
 * {@code COURSE_SECTION_AVAILABILITY_CHANGED}. */
final class AvailabilityRecorder {
  /** Registro de diagnóstico. */
  private static final Logger LOG = LoggerFactory.getLogger(AvailabilityRecorder.class);
  /** Campo del material con su sección. */
  private static final String MATERIAL_SECTION_FIELD = "course_section_id";
  /** Campo del evento de cambio con la sección. */
  private static final String SECTION_FIELD = "section_id";
  /** Inicio de la ventana. */
  private static final String FROM_FIELD = "available_from";
  /** Fin de la ventana. */
  private static final String UNTIL_FIELD = "available_until";

  /** Dónde se guarda; {@code null} en los constructores de prueba. */
  private final MaterialSectionPort availability;

  /** @param availabilityParam dónde se guarda, o {@code null} para no guardar */
  AvailabilityRecorder(MaterialSectionPort availabilityParam) {
    this.availability = availabilityParam;
  }

  /** Toma la ventana de un material publicado cuando trae sección y al menos un
   * extremo de la ventana; el material de la cohorte no tiene ventana. Un evento
   * sin ventana deja la que hubiera.
   * @param payload nodo `payload` de un {@code COURSE_MATERIAL_PUBLISHED}
   * @param courseCohortId cohorte ya validada
   * @param materialId material ya validado */
  void recordFromMaterial(JsonNode payload, String courseCohortId, String materialId) {
    if (availability == null || !payload.has(MATERIAL_SECTION_FIELD)
        || (!payload.has(FROM_FIELD) && !payload.has(UNTIL_FIELD))) {
      return;
    }
    JsonNode sectionNode = payload.get(MATERIAL_SECTION_FIELD);
    if (sectionNode.isNull()) {
      return;
    }
    UUID section;
    try {
      section = UUID.fromString(sectionNode.asText());
    } catch (IllegalArgumentException notUuid) {
      LOG.warn("course_section_id inválido, ventana ignorada [materialId={}]", materialId);
      return;
    }
    try {
      availability.putWindow(UUID.fromString(courseCohortId), section,
          instant(payload, FROM_FIELD), instant(payload, UNTIL_FIELD));
    } catch (DateTimeParseException invalidWindow) {
      LOG.warn("ventana de sección inválida, se ignora [materialId={}]", materialId);
    }
  }

  /** Aplica un {@code COURSE_SECTION_AVAILABILITY_CHANGED} ya validado por el
   * listener: la sección y la cohorte son UUID y los extremos ISO-8601 o nulos.
   * @param payload nodo `payload` del evento
   * @param courseCohortId cohorte ya validada */
  void recordSectionChanged(JsonNode payload, String courseCohortId) {
    if (availability == null) {
      return;
    }
    availability.putWindow(UUID.fromString(courseCohortId), UUID.fromString(text(payload, SECTION_FIELD)),
        instant(payload, FROM_FIELD), instant(payload, UNTIL_FIELD));
  }

  private static Instant instant(JsonNode payload, String field) {
    String value = text(payload, field);
    return value == null ? null : Instant.parse(value);
  }

  private static String text(JsonNode payload, String field) {
    JsonNode node = payload.get(field);
    return node == null || node.isNull() ? null : node.asText();
  }
}

