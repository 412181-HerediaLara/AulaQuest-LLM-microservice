package ar.edu.utn.frc.tup.piv.llm.contract.fixtures;

/** Broken request DTO used to prove the deserialization side is inspected. */
public record FixtureUnannotatedRequest(String someField, String id) {}
