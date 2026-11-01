package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Optional;
import java.util.UUID;

/** Reads from Backoffice the effective value of a parameter for one
 * organization: the override of that organization, or else the platform
 * default. */
public interface ParameterSourcePort {

  /** @param organizationId organization the value is read for; never inferred
   * @param key parameter key, e.g. {@code PAR-14}
   * @return its effective value, or empty if Backoffice has none
   * @throws RuntimeException if Backoffice does not answer */
  Optional<JsonNode> read(UUID organizationId, String key);
}
