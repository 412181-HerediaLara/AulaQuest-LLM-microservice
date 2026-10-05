package ar.edu.utn.frc.tup.piv.llm.contract.fixtures;

import com.fasterxml.jackson.annotation.JsonProperty;

/** Valid request DTO. */
public record FixtureAnnotatedRequest(
    @JsonProperty("some_field") String someField, String id) {}
