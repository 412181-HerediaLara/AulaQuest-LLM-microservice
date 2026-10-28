package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.calibration;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.UUID;

// Perfil de calibración institucional expuesto en el contrato HTTP, en
// snake_case.
public record InstitutionalProfileResponse(
    @JsonProperty("golden_set_version_id") UUID goldenSetVersionId,
    @JsonProperty("rubric_version_id") UUID rubricVersionId,
    @JsonProperty("configured_at") Instant configuredAt) { }
