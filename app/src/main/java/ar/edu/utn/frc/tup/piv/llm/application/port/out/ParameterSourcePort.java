package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Optional;

/** Lee de Backoffice el valor vigente de un parámetro global. */
public interface ParameterSourcePort {

  /** @param key clave del parámetro, p. ej. {@code PAR-14}
   * @return su valor vigente, o vacío si Backoffice no lo tiene
   * @throws RuntimeException si Backoffice no responde */
  Optional<JsonNode> read(String key);
}
