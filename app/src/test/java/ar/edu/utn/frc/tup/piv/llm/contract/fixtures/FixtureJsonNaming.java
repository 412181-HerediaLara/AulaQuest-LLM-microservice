package ar.edu.utn.frc.tup.piv.llm.contract.fixtures;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

/**
 * Boundary DTO that hides its wire names behind {@code @JsonNaming}; forbidden because every
 * multi-word component must declare {@code @JsonProperty} explicitly.
 */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record FixtureJsonNaming(String someField, String id) {}
