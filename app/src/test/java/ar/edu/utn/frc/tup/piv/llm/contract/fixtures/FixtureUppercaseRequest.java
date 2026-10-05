package ar.edu.utn.frc.tup.piv.llm.contract.fixtures;

import com.fasterxml.jackson.annotation.JsonProperty;

/** Boundary DTO with a SCREAMING_SNAKE property that is not a rubric dimension key. */
public record FixtureUppercaseRequest(@JsonProperty("CLIENT_ID") String clientId) {}
