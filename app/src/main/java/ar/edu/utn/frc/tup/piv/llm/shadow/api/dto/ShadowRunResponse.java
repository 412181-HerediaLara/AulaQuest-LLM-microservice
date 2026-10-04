package ar.edu.utn.frc.tup.piv.llm.shadow.api.dto;

import ar.edu.utn.frc.tup.piv.llm.shadow.domain.ShadowRun;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import java.util.UUID;

/** Corrida shadow expuesta en el contrato HTTP con los accessors planos del dominio. */
public record ShadowRunResponse(
    UUID id,
    @JsonProperty("course_id") UUID courseId,
    @JsonProperty("baseline_rubric_version_id") UUID baselineRubricVersionId,
    @JsonProperty("candidate_rubric_version_id") UUID candidateRubricVersionId,
    ShadowRun.Source source,
    @JsonProperty("golden_set_version_id") UUID goldenSetVersionId,
    @JsonProperty("sample_size") int sampleSize,
    @JsonProperty("divergence_threshold") double divergenceThreshold,
    ShadowRun.State state,
    int progress,
    ShadowSummaryResponse summary,
    @JsonProperty("failure_code") String failureCode,
    @JsonProperty("created_by_user_id") UUID createdByUserId,
    @JsonProperty("created_at") OffsetDateTime createdAt,
    @JsonProperty("started_at") OffsetDateTime startedAt,
    @JsonProperty("finished_at") OffsetDateTime finishedAt) {

  /** @param run corrida de dominio a exponer
   * @return el DTO de frontera con nombres de cable snake_case */
  public static ShadowRunResponse from(ShadowRun run) {
    return new ShadowRunResponse(
        run.id(),
        run.courseId(),
        run.baselineRubricVersionId(),
        run.candidateRubricVersionId(),
        run.source(),
        run.goldenSetVersionId(),
        run.sampleSize(),
        run.divergenceThreshold(),
        run.state(),
        run.progress(),
        ShadowSummaryResponse.from(run.summary()),
        run.failureCode(),
        run.createdByUserId(),
        run.createdAt(),
        run.startedAt(),
        run.finishedAt());
  }
}
