package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.calibration;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

// Grupo de estabilidad de calibración expuesto en el contrato HTTP, en
// snake_case.
public record StabilityGroupResponse(
    UUID id,
    String state,
    @JsonProperty("mae_spread") BigDecimal maeSpread,
    @JsonProperty("created_at") Instant createdAt,
    @JsonProperty("finished_at") Instant finishedAt,
    List<CalibrationRunResponse> runs) { }
