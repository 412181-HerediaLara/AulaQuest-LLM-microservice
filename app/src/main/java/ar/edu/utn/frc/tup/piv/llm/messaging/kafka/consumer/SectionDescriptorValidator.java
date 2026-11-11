package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.SectionContent;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/** Valida el descriptor de un material SECTION publicado por Cursos (SDD 10). */
final class SectionDescriptorValidator {

  /** Servicio dueño del evento. */
  private static final String OWNER_SERVICE = "courses-service";

  /** Idioma ISO 639-1. */
  private static final Pattern LANGUAGE = Pattern.compile("^[a-z]{2}$");

  /** Versión mínima admitida del material (contrato §5.2). */
  private static final int MIN_VERSION = 1;

  /** Longitud máxima del texto de una sección (100.000 caracteres, SDD 10). */
  private static final int MAX_TEXT_LENGTH = 100_000;

  private SectionDescriptorValidator() { }

  // Campos del descriptor ya parseados; url..hasObject son exclusivos de FILE.
  record SectionPublished(
      String courseCohortId,
      String materialId,
      int version,
      String format,
      String text,
      String uploadedBy,
      String ownerService,
      String publishedAt,
      String language,
      String url,
      String contentHash,
      String sizeBytes,
      String mediaType,
      String fileName,
      boolean hasObject) { }

  /**
   * Valida un descriptor de sección teórica.
   *
   * @param section campos de la sección ya parseados
   * @return el motivo de rechazo, o {@code null} si es válido
   */
  static String reject(SectionPublished section) {
    String exclusive = rejectExclusiveFileFields(section);
    if (exclusive != null) {
      return exclusive;
    }
    if (!isUuid(section.courseCohortId()) || !isUuid(section.materialId())) {
      return "COURSE_MATERIAL_PUBLISHED sin course_cohort_id o material_id válidos";
    }
    if (section.version() < MIN_VERSION) {
      return "COURSE_MATERIAL_PUBLISHED sin version válida";
    }
    if (!isSectionFormat(section.format())) {
      return "COURSE_MATERIAL_PUBLISHED con section_content.format no reconocido "
          + "(se espera HTML o MARKDOWN)";
    }
    if (isBlank(section.text())) {
      return "COURSE_MATERIAL_PUBLISHED con section_content.text vacío";
    }
    if (section.text().length() > MAX_TEXT_LENGTH) {
      return "COURSE_MATERIAL_PUBLISHED con section_content.text supera el límite de caracteres";
    }
    if (!isUuid(section.uploadedBy()) || !OWNER_SERVICE.equals(section.ownerService())) {
      return "COURSE_MATERIAL_PUBLISHED sin ownership válido";
    }
    if (!isIsoZ(section.publishedAt())) {
      return "COURSE_MATERIAL_PUBLISHED sin published_at válido";
    }
    if (!isBlank(section.language()) && !LANGUAGE.matcher(section.language()).matches()) {
      return "COURSE_MATERIAL_PUBLISHED con language fuera de ISO 639-1";
    }
    return null;
  }

  /**
   * @param format formato declarado en {@code section_content.format}
   * @return {@code true} si es un formato de sección soportado (HTML o MARKDOWN)
   */
  private static boolean isSectionFormat(String format) {
    try {
      SectionContent.Format.fromString(format);
      return true;
    } catch (IllegalArgumentException unsupported) {
      return false;
    }
  }

  /**
   * Rechaza los campos de referencia de {@code FILE} cuando viajan en un
   * {@code SECTION}: el contrato v1.9.0 no los permite en este origen.
   *
   * @param section descriptor de sección ya parseado
   * @return el motivo de rechazo, o {@code null} si no trae campos exclusivos
   */
  private static String rejectExclusiveFileFields(SectionPublished section) {
    List<String> presentes = new ArrayList<>();
    if (!isBlank(section.url())) {
      presentes.add("url");
    }
    if (!isBlank(section.contentHash())) {
      presentes.add("content_hash");
    }
    if (!isBlank(section.sizeBytes())) {
      presentes.add("size_bytes");
    }
    if (!isBlank(section.mediaType())) {
      presentes.add("media_type");
    }
    if (!isBlank(section.fileName())) {
      presentes.add("file_name");
    }
    if (presentes.isEmpty() && !section.hasObject()) {
      return null;
    }
    return "COURSE_MATERIAL_PUBLISHED con campos de referencia de FILE no permitidos en SECTION"
        + (presentes.isEmpty() ? "" : ": " + String.join(", ", presentes));
  }

  private static boolean isUuid(String value) {
    if (isBlank(value)) {
      return false;
    }
    try {
      UUID.fromString(value);
      return true;
    } catch (IllegalArgumentException notUuid) {
      return false;
    }
  }

  private static boolean isIsoZ(String value) {
    if (value == null || !value.endsWith("Z")) {
      return false;
    }
    try {
      return Instant.parse(value) != null;
    } catch (DateTimeParseException notIso) {
      return false;
    }
  }

  private static boolean isBlank(String value) {
    return value == null || value.isBlank();
  }
}
