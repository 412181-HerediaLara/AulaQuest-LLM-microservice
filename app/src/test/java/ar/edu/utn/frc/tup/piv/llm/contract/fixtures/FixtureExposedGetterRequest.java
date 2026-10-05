package ar.edu.utn.frc.tup.piv.llm.contract.fixtures;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.AssertTrue;

/** Broken request DTO: the camelCase Bean Validation getter is not ignored by Jackson. */
public record FixtureExposedGetterRequest(@JsonProperty("some_field") String someField) {

  /** @return validation helper that Jackson exposes as {@code knownValue} */
  @AssertTrue
  public boolean isKnownValue() {
    return true;
  }
}
