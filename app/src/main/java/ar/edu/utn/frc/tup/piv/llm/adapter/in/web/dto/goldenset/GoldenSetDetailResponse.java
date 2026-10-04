package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.goldenset;

import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetDetail;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.UUID;

/** Frontera HTTP en snake_case de {@link GoldenSetDetail}: detalle de una
 * versión con sus casos, sin exponer el tipo de {@code domain}. */
public record GoldenSetDetailResponse(
    UUID id,
    @JsonProperty("family_id") UUID familyId,
    String name,
    int version,
    String state,
    @JsonProperty("based_on_version_id") UUID basedOnVersionId,
    List<GoldenSetDetailCaseResponse> cases) {

  /** @param source detalle de dominio
   * @return el DTO de frontera equivalente */
  public static GoldenSetDetailResponse from(GoldenSetDetail source) {
    return new GoldenSetDetailResponse(
        source.id(),
        source.familyId(),
        source.name(),
        source.version(),
        source.state(),
        source.basedOnVersionId(),
        source.cases() == null
            ? null
            : source.cases().stream().map(GoldenSetDetailCaseResponse::from).toList());
  }
}
