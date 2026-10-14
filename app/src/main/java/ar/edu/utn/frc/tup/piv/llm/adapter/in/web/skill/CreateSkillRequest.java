package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.skill;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
/* Request body for creating a versioned skill. */
public record CreateSkillRequest(
    @JsonProperty("skill_key") String skillKey,
    @NotBlank @Size(max = MAX_NAME_LENGTH) String name,
    @Size(max = MAX_DESCRIPTION_LENGTH) String description,
    String visibility,
    @NotBlank @JsonProperty("content_markdown") String contentMarkdown,
    @JsonProperty("course_ids") List<UUID> courseIds,
    @JsonProperty("course_cohort_id") UUID courseCohortId,
    List<String> tags) {
  /** Maximum display-name length. */
  public static final int MAX_NAME_LENGTH = 120;
  /** Maximum description length. */
  public static final int MAX_DESCRIPTION_LENGTH = 500;
}
