package ar.edu.utn.frc.tup.piv.llm.contract.fixtures;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Map;

/**
 * Fixture for the exemptions block: SCREAMING_SNAKE data keys (rubric criteria), the frozen
 * {@code challengeContext} property, and a dynamic map whose keys are user-chosen data.
 */
public record FixtureExemptions(
    @JsonProperty("AUTONOMY") String autonomy,
    @JsonProperty("CLARITY") String clarity,
    String challengeContext,
    Map<String, String> values) {}
