package ar.edu.utn.frc.tup.piv.llm.moderation.api.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.Map;

/** Lo que recomienda calibrar con las respuestas guardadas.
 * @param providers una entrada por proveedor habilitado */
public record ModerationPolicyCalibrationResponse(
    @JsonProperty("providers") List<Item> providers) {

  /** @param provider id del proveedor
   * @param decidesBy SCORE o CATEGORY
   * @param thresholds recomendados, o los vigentes si decide por categoría
   * @param providerCategories severidad por categoría; solo si decide por ella
   * @param tally cómo bloquea el set de calibración con eso
   * @param matchesActive true si la política vigente ya es la recomendada */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record Item(
      @JsonProperty("provider") String provider,
      @JsonProperty("decides_by") String decidesBy,
      @JsonProperty("thresholds") ModerationPolicyVersionRequest.Threshold thresholds,
      @JsonProperty("provider_categories") Map<String, String> providerCategories,
      @JsonProperty("tally") Tally tally,
      @JsonProperty("matches_active") boolean matchesActive) {
  }

  /** @param blocked casos a bloquear que se bloquearon
   * @param blocking casos que debían bloquearse
   * @param falsePositives casos BAJA que se bloquearon */
  public record Tally(
      @JsonProperty("blocked") int blocked,
      @JsonProperty("blocking") int blocking,
      @JsonProperty("false_positives") int falsePositives) {
  }
}
