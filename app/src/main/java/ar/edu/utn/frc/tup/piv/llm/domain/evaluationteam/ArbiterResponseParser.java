package ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/** Lee la respuesta estructurada del árbitro: por dimensión, CHOSEN con lado,
 * regla específica (no solo P3) y motivo obligatorio, o DOUBT con motivo. Un CHOSEN sin motivo o que cita solo P3
 * invalida la respuesta (se reintenta una vez y después queda en duda); otra decisión mal formada queda como duda.
 * Que la regla exista lo controla {@link EvaluationArbiter}. */
public final class ArbiterResponseParser {
  /** Versión del formato que pide el prompt del árbitro. */
  public static final String SCHEMA_VERSION = "arbiter-1.0";
  /** Regla general de comparación con el ancla: no alcanza como regla que decide. */
  private static final String GENERIC_RULE = "P3";
  /** Decisión de elegir un lado. */
  private static final String CHOSEN = "CHOSEN";
  /** Decisión de declarar duda. */
  private static final String DOUBT = "DOUBT";
  /** Parser compartido del JSON del proveedor. */
  private static final ObjectMapper MAPPER = new ObjectMapper();

  private ArbiterResponseParser() { }

  /** @param json respuesta del árbitro, ya sin Markdown alrededor
   * @return la decisión propuesta por clave de dimensión; la primera de cada una
   * @throws InvalidModelResponseException si la respuesta no es un objeto JSON
   *     con la versión y el arreglo de decisiones */
  public static Map<String, ArbiterDecision> parse(String json) {
    JsonNode root = readRoot(json);
    if (!SCHEMA_VERSION.equals(root.path("schemaVersion").asText())) {
      throw new InvalidModelResponseException("schemaVersion debe ser \"" + SCHEMA_VERSION + "\"");
    }
    JsonNode decisions = root.get("decisions");
    if (decisions == null || !decisions.isArray()) {
      throw new InvalidModelResponseException("Falta el arreglo \"decisions\"");
    }
    Map<String, ArbiterDecision> parsed = new LinkedHashMap<>();
    for (JsonNode entry : decisions) {
      String dimension = entry.path("dimension").asText("").trim();
      if (!dimension.isEmpty()) {
        parsed.putIfAbsent(dimension, decisionOf(entry));
      }
    }
    return parsed;
  }

  private static ArbiterDecision decisionOf(JsonNode entry) {
    String kind = entry.path("decision").asText("").trim();
    if (CHOSEN.equalsIgnoreCase(kind)) {
      Optional<ArbiterSide> side = ArbiterSide.parse(entry.path("side").asText(null));
      String rule = entry.path("rule").asText("").trim();
      if (side.isPresent() && !rule.isEmpty()) {
        String reason = entry.path("reason").asText("").strip();
        String dimension = entry.path("dimension").asText("").trim();
        if (reason.isEmpty()) {
          throw new InvalidModelResponseException("El árbitro eligió en " + dimension + " sin explicar el motivo (reason)");
        }
        if (GENERIC_RULE.equalsIgnoreCase(rule)) {
          throw new InvalidModelResponseException("El árbitro citó solo " + GENERIC_RULE + " en " + dimension
              + ": tiene que citar la regla o el ancla específica que decide");
        }
        return new ArbiterDecision.Chosen(side.get(), rule, reason);
      }
      return new ArbiterDecision.Doubt("El árbitro eligió sin indicar el lado o la regla que cita");
    }
    if (DOUBT.equalsIgnoreCase(kind)) {
      String reason = entry.path("reason").asText("").trim();
      return new ArbiterDecision.Doubt(reason.isEmpty() ? "El árbitro declaró duda sin motivo" : reason);
    }
    return new ArbiterDecision.Doubt("Decisión del árbitro inválida: '" + kind + "'");
  }

  private static JsonNode readRoot(String json) {
    if (json == null || json.isBlank()) {
      throw new InvalidModelResponseException("La respuesta del árbitro llegó vacía");
    }
    try {
      JsonNode root = MAPPER.readTree(json);
      if (root == null || !root.isObject()) {
        throw new InvalidModelResponseException("La respuesta del árbitro debe ser un objeto JSON");
      }
      return root;
    } catch (JsonProcessingException malformed) {
      throw new InvalidModelResponseException("La respuesta del árbitro no es JSON válido", malformed);
    }
  }
}
