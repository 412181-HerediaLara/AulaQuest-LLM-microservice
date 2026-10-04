package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.provider;

import com.fasterxml.jackson.annotation.JsonProperty;

// DTO de frontera HTTP para Usage; componentes en snake_case.
public record UsageResponse(
    @JsonProperty("input_tokens") long inputTokens,
    @JsonProperty("output_tokens") long outputTokens,
    @JsonProperty("admin_tests") long adminTests,
    long evaluations) { }
