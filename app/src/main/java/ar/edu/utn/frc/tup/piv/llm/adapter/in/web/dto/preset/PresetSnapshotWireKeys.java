package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.preset;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Set;

/**
 * Renombra a snake_case las claves estructurales de los snapshots de plantilla
 * al salir por HTTP. El JSONB, el hash de idempotencia y los servicios no se
 * tocan: la conversión es de frontera, no muta el nodo de entrada.
 */
final class PresetSnapshotWireKeys {
  /** Subárboles opacos: su clave y todo su contenido viajan tal cual (dato). */
  private static final Set<String> OPAQUE_SUBTREES =
      Set.of("transcript", "challengeContext", "metadata");
  /** Propiedades cuyo nombre es estructural pero cuyas claves internas son dato. */
  private static final Set<String> MAP_DATA_KEYS =
      Set.of("referenceScores", "scoreJustifications");

  private PresetSnapshotWireKeys() {
    // Utilidad estática: no se instancia.
  }

  /**
   * @param node snapshot tal como lo arma el servicio, con claves en camelCase.
   * @return copia con las claves estructurales en snake_case, o el mismo valor.
   */
  static JsonNode toWire(JsonNode node) {
    if (node == null) {
      return null;
    }
    if (node.isArray()) {
      ArrayNode array = JsonNodeFactory.instance.arrayNode();
      node.forEach(element -> array.add(toWire(element)));
      return array;
    }
    if (!node.isObject()) {
      return node.deepCopy();
    }
    ObjectNode result = JsonNodeFactory.instance.objectNode();
    node.fields().forEachRemaining(entry -> {
      String key = entry.getKey();
      if (OPAQUE_SUBTREES.contains(key)) {
        result.set(key, entry.getValue().deepCopy());
      } else if (MAP_DATA_KEYS.contains(key)) {
        result.set(toSnakeCase(key), entry.getValue().deepCopy());
      } else {
        result.set(toSnakeCase(key), toWire(entry.getValue()));
      }
    });
    return result;
  }

  /** @param key clave estructural en camelCase.
   * @return la misma clave en snake_case. */
  private static String toSnakeCase(String key) {
    StringBuilder snake = new StringBuilder(key.length());
    for (int index = 0; index < key.length(); index++) {
      char character = key.charAt(index);
      if (Character.isUpperCase(character)) {
        if (index > 0 && snake.charAt(snake.length() - 1) != '_') {
          snake.append('_');
        }
        snake.append(Character.toLowerCase(character));
      } else {
        snake.append(character);
      }
    }
    return snake.toString();
  }
}
