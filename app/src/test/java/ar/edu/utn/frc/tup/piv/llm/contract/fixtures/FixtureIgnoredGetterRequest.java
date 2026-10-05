package ar.edu.utn.frc.tup.piv.llm.contract.fixtures;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.AssertTrue;

/** Valid request DTO: its camelCase Bean Validation getter is ignored by Jackson. */
public record FixtureIgnoredGetterRequest(@JsonProperty("some_field") String someField) {

  /** @return validation helper that never reaches the wire */
  @JsonIgnore
  @AssertTrue
  public boolean isKnownValue() {
    return true;
  }
}
