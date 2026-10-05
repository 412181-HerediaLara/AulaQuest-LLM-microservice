package ar.edu.utn.frc.tup.piv.llm.contract.fixtures;

import com.fasterxml.jackson.annotation.JsonProperty;

/** Valid boundary DTO: the multi-word component declares its snake_case wire name. */
public record FixtureAnnotatedResponse(
    @JsonProperty("some_field") String someField, String id) {}
