package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record ChallengeCalibrationRequest(
    @JsonProperty("challenge_id") UUID challengeId,
    @NotNull @JsonProperty("baseline_run_id") UUID baselineRunId,
    @JsonProperty("idempotency_key") UUID idempotencyKey) { }
