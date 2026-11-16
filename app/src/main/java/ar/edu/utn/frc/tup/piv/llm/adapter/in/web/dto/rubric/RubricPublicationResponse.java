package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rubric;

import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationExpirationService.RecalibrationNotice;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Respuesta de publicar una rúbrica del curso. Publicar no expira la calibración vigente: si esa calibración usa la
 * rúbrica, {@code recalibration_required} es {@code true} y {@code message} explica qué hacer.
 *
 * @param recalibrationRequired hace falta recalibrar para que la evaluación use la versión publicada
 * @param message aviso para el docente; solo viene cuando hace falta recalibrar
 */
public record RubricPublicationResponse(
    @JsonProperty("recalibration_required") boolean recalibrationRequired,
    @JsonInclude(JsonInclude.Include.NON_NULL) String message) {

  /**
   * @param notice aviso de la publicación
   * @return respuesta serializable
   */
  public static RubricPublicationResponse from(RecalibrationNotice notice) {
    return new RubricPublicationResponse(notice.required(), notice.message());
  }
}
