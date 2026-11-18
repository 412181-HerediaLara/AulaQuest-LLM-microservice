package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.MaterialSectionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialPlacement;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Guarda la sección de Cursos de cada material publicado, para el filtro de
 * material público del agente (V180), y su unidad y orden de unidad para el
 * alcance del tutor (V191, HU 11990). */
final class MaterialSectionRecorder {
  /** Registro de diagnóstico. */
  private static final Logger LOG = LoggerFactory.getLogger(MaterialSectionRecorder.class);
  /** Campo del payload con la sección. */
  private static final String SECTION_FIELD = "course_section_id";

  /** Dónde se guarda; {@code null} en los constructores de prueba. */
  private final MaterialSectionPort sections;
  /** Ventana de disponibilidad de la sección de cada material (SDD 18). */
  private final SectionAvailabilityRecorder availability;

  /** @param sectionsParam dónde se guarda, o {@code null} para no guardar
   * @param ignoredWindowParam aviso de una ventana inválida en un material publicado */
  MaterialSectionRecorder(MaterialSectionPort sectionsParam, Runnable ignoredWindowParam) {
    this.sections = sectionsParam;
    this.availability = new SectionAvailabilityRecorder(sectionsParam, ignoredWindowParam);
  }

  /** @param payload nodo `payload` de un {@code COURSE_SECTION_AVAILABILITY_CHANGED}
   * @return el motivo de rechazo, o {@code null} si el evento es válido */
  String availabilityChanged(JsonNode payload) {
    return availability.changed(payload);
  }

  /** Un evento sin el campo deja la sección desconocida; {@code null} es
   * material de la cohorte, sin sección. Con el campo, el evento trae la
   * ubicación completa: la unidad y su orden ausentes o inválidos se borran.
   * @param payload nodo `payload` de un {@code COURSE_MATERIAL_PUBLISHED}
   * @param courseCohortId cohorte ya validada
   * @param materialId material ya validado */
  void record(JsonNode payload, String courseCohortId, String materialId) {
    availability.published(payload, courseCohortId);
    if (sections == null || !payload.has(SECTION_FIELD)) {
      return;
    }
    JsonNode field = payload.get(SECTION_FIELD);
    UUID section = null;
    if (!field.isNull()) {
      try {
        section = UUID.fromString(field.asText());
      } catch (IllegalArgumentException notUuid) {
        LOG.warn("course_section_id inválido, sección desconocida [materialId={}]", materialId);
        return;
      }
    }
    MaterialPlacement read = MaterialPlacementReader.read(payload);
    sections.putPlacement(UUID.fromString(courseCohortId), materialId,
        read == null
            ? new MaterialPlacement(section, null, null)
            : new MaterialPlacement(section, read.unitSectionId(), read.unitOrder()));
  }
}
