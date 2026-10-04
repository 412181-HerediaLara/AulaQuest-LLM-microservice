package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.goldenset;

import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetUpdateProposal;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import java.util.UUID;

/** Frontera HTTP en snake_case de {@link GoldenSetUpdateProposal}: propuesta de
 * actualización de golden set sin exponer el tipo de {@code domain}. */
public record GoldenSetUpdateProposalResponse(
    UUID id,
    @JsonProperty("course_id") UUID courseId,
    @JsonProperty("course_family_id") UUID courseFamilyId,
    @JsonProperty("base_version_id") UUID baseVersionId,
    @JsonProperty("base_version") int baseVersion,
    @JsonProperty("base_case_count") int baseCaseCount,
    @JsonProperty("detected_at") OffsetDateTime detectedAt) {

  /** @param source propuesta de dominio
   * @return el DTO de frontera equivalente */
  public static GoldenSetUpdateProposalResponse from(GoldenSetUpdateProposal source) {
    return new GoldenSetUpdateProposalResponse(
        source.id(),
        source.courseId(),
        source.courseFamilyId(),
        source.baseVersionId(),
        source.baseVersion(),
        source.baseCaseCount(),
        source.detectedAt());
  }
}
