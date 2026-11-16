package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rubric;

import ar.edu.utn.frc.tup.piv.llm.application.service.CourseRubricPackService.PublishedPack;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;

/**
 * Pack publicado: los mismos campos de {@link RubricPackResponse} más el aviso de recalibración. Publicar no expira la
 * calibración vigente; si la usa, {@code recalibration_required} es {@code true}.
 *
 * @param pack versión publicada, con sus campos planos
 * @param recalibrationRequired hace falta recalibrar para que la evaluación use la versión publicada
 * @param message aviso para el docente; solo viene cuando hace falta recalibrar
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
