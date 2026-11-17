package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.Map;

/** Checks the destination before a student credential is sent. */
public interface StudentEndpointCheckPort {
  /** @param providerKey provider protocol
   * @param configuration public provider configuration */
  void requireStudentEndpoint(String providerKey, Map<String, String> configuration);
}
