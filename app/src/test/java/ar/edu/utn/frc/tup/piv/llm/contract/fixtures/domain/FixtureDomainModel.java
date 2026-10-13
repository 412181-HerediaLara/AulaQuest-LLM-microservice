package ar.edu.utn.frc.tup.piv.llm.contract.fixtures.domain;

/** Internal domain type; reaching the wire must be reported as a LEAK. */
public record FixtureDomainModel(String someField, String id) {}
