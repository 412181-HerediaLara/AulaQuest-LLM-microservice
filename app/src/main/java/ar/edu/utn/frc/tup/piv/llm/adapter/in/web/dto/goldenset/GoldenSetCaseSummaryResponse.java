package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.goldenset;

import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetCaseSummary;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.UUID;

/** Frontera HTTP en snake_case de {@link GoldenSetCaseSummary}: resumen de un
 * caso de golden set sin exponer el tipo de {@code domain}. */
public record GoldenSetCaseSummaryResponse(
    UUID id,
    int order,
    String author,
    @JsonProperty("review_state") String reviewState) {

  /** @param source resumen de dominio
   * @return el DTO de frontera equivalente */
  public static GoldenSetCaseSummaryResponse from(GoldenSetCaseSummary source) {
    return new GoldenSetCaseSummaryResponse(
        source.id(), source.order(), source.author(), source.reviewState());
  }
}
