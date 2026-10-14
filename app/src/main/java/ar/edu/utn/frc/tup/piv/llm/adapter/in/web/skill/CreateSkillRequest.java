package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.skill;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
@SuppressWarnings("PMD.CommentSize") // Checkstyle requires complete docs for legacy constructor parameters.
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

  /** Creates a request using the legacy constructor contract without tags.
   * @param skillKeyParam skill family key
   * @param nameParam display name
   * @param descriptionParam optional description
   * @param visibilityParam requested visibility
   * @param contentMarkdownParam immutable content
   * @param courseIdsParam optional course associations
   * @param courseCohortIdParam primary course association */
  public CreateSkillRequest(String skillKeyParam, String nameParam, String descriptionParam,
      String visibilityParam, String contentMarkdownParam, List<UUID> courseIdsParam,
      UUID courseCohortIdParam) {
    this(skillKeyParam, nameParam, descriptionParam, visibilityParam, contentMarkdownParam,
        courseIdsParam, courseCohortIdParam, null);
  }
}
