package ar.edu.utn.frc.tup.piv.llm.contract.fixtures;

/** Broken boundary DTO: the multi-word component stays camelCase on the wire. */
public record FixtureUnannotatedResponse(String someField, String id) {}
