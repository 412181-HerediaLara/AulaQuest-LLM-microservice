package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record RebaseRequest(
    @NotNull @JsonProperty("baseline_run_id") UUID baselineRunId,
    @JsonProperty("expected_revision") long expectedRevision) { }
