package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.skill;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import java.util.UUID;

/** Request to create a new immutable Markdown version.
 * @param contentMarkdown declarative Markdown
 * @param versionNumber optional explicit family version
 * @param courseCohortId authorized course/cohort partition
 */
public record CreateSkillVersionRequest(
    @NotBlank @JsonProperty("content_markdown") String contentMarkdown,
    @JsonProperty("version_number") Integer versionNumber,
    @JsonProperty("course_cohort_id") UUID courseCohortId) {
}
