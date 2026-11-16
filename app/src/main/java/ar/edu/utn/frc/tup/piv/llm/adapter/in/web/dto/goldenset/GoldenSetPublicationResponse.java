package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.goldenset;

import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationExpirationService.RecalibrationNotice;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Respuesta de publicar un Golden Set del curso. Publicar no expira la calibración vigente: si esa calibración usa el
 * golden set, {@code recalibration_required} es {@code true} y {@code message} explica qué hacer.
 *
 * @param recalibrationRequired hace falta recalibrar para que la evaluación use la versión publicada
 * @param message aviso para el docente; solo viene cuando hace falta recalibrar
 */
public record GoldenSetPublicationResponse(
    @JsonProperty("recalibration_required") boolean recalibrationRequired,
    @JsonInclude(JsonInclude.Include.NON_NULL) String message) {

  /**
   * @param notice aviso de la publicación
   * @return respuesta serializable
   */
  public static GoldenSetPublicationResponse from(RecalibrationNotice notice) {
    return new GoldenSetPublicationResponse(notice.required(), notice.message());
  }
}
