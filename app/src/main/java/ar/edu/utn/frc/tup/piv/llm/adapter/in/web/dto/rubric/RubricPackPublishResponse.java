package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rubric;

import ar.edu.utn.frc.tup.piv.llm.application.service.CourseRubricPackService.PublishedPack;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;

/**
 * Pack publicado: campos de {@link RubricPackResponse} más el aviso de
 * recalibración (publicar no expira la calibración vigente).
 * @param pack versión publicada, con sus campos planos
 * @param recalibrationRequired hay que recalibrar para usar la versión
 * @param message aviso para el docente; solo si hace falta recalibrar
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record RubricPackPublishResponse(
    @JsonUnwrapped RubricPackResponse pack,
    @JsonProperty("recalibration_required") boolean recalibrationRequired,
    @JsonInclude(JsonInclude.Include.NON_NULL) String message) {

  /**
   * @param published pack publicado con su aviso
   * @return respuesta serializable
   */
  public static RubricPackPublishResponse from(PublishedPack published) {
    return new RubricPackPublishResponse(RubricPackResponse.from(published.pack()),
        published.recalibration().required(), published.recalibration().message());
  }
}
