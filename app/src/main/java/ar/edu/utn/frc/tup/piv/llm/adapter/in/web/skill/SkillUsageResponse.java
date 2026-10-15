package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.skill;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.UUID;

public record SkillUsageResponse(
    @JsonProperty("skill_version_id") UUID skillVersionId,
    @JsonProperty("course_id") UUID courseId,
    @JsonProperty("challenge_id") UUID challengeId,
    @JsonProperty("calibration_run_id") UUID calibrationRunId,
    @JsonProperty("attempt_id") UUID attemptId,
    @JsonProperty("usage_kind") String usageKind,
    @JsonProperty("snapshot_hash") String snapshotHash,
    @JsonProperty("used_at") Instant usedAt) {
}
