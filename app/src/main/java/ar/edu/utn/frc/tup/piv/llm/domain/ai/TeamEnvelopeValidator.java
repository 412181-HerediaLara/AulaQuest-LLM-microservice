package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** Forma mínima de la respuesta del evaluador B y del árbitro: un objeto
 * JSON. El esquema completo (dimensiones, niveles, citas y reglas) lo
 * validan sus parsers, que conocen las dimensiones y las reglas. */
final class TeamEnvelopeValidator {
  /** Parser compartido del JSON del proveedor. */
  private static final ObjectMapper JSON = new ObjectMapper();

  private TeamEnvelopeValidator() { }

  /** @param text respuesta cruda del modelo
   * @throws InvalidModelResponseException si está vacía o no es un objeto */
  static void validate(String text) {
    if (text == null || text.isBlank()) {
      throw new InvalidModelResponseException("La respuesta del modelo llegó vacía");
    }
    try {
      JsonNode root = JSON.readTree(text);
      if (root == null || !root.isObject()) {
        throw new InvalidModelResponseException("La respuesta del equipo debe ser un objeto JSON");
      }
    } catch (JsonProcessingException malformed) {
      throw new InvalidModelResponseException("La respuesta del equipo no es JSON válido", malformed);
    }
  }
}
