package ar.edu.utn.frc.tup.piv.llm.application.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Describe la forma de una respuesta del modelo para diagnosticar fallos.
 * Solo expone claves acotadas, tipos y largos, nunca valores: la respuesta
 * puede contener la solución esperada del desafío. */
final class ResponseShape {
  /** Largo máximo de un nombre de clave que se muestra. */
  private static final int MAX_KEY_LENGTH = 24;
  /** Cantidad máxima de claves distintas que se listan. */
  private static final int MAX_KEYS = 12;
  /** Largo de un SHA-256 en hexadecimal. */
  private static final int HASH_LENGTH = 64;

  private ResponseShape() { }

  /** @param json mapper para leer la respuesta
   * @param raw respuesta cruda del modelo
   * @return resumen de claves, tipos y largos, sin valores */
  static String describe(ObjectMapper json, String raw) {
    String text = raw == null ? "" : raw.trim();
    String prefix = "largo=" + text.length() + ", empieza con llave=" + text.startsWith("{")
        + ", termina con llave=" + text.endsWith("}");
    try {
      JsonNode root = json.readTree(text);
      if (root == null || !root.isObject()) {
        return prefix + ", raíz=" + (root == null || root.isMissingNode() ? "vacía" : root.getNodeType());
      }
      return prefix + ", claves=" + keys(root) + ", profileHash=" + hash(root.get("profileHash"))
          + ", scores=" + scores(root.get("scores"));
    } catch (Exception notJson) {
      return prefix + ", JSON no interpretable";
    }
  }

  private static String hash(JsonNode node) {
    if (node == null) {
      return "ausente";
    }
    return node.isTextual() ? "texto de " + node.textValue().length() + " (esperado "
        + HASH_LENGTH + ")" : node.getNodeType().toString();
  }

  private static String scores(JsonNode node) {
    if (node == null) {
      return "ausente";
    }
    if (!node.isArray()) {
      return node.getNodeType().toString();
    }
    Set<String> itemShapes = new LinkedHashSet<>();
    for (JsonNode item : node) {
      itemShapes.add(item.isObject() ? "{" + itemFields(item) + "}" : item.getNodeType().toString());
    }
    return node.size() + " ítems " + itemShapes;
  }

  private static String itemFields(JsonNode item) {
    List<String> fields = new ArrayList<>();
    Iterator<String> names = item.fieldNames();
    while (names.hasNext() && fields.size() < MAX_KEYS) {
      String name = names.next();
      fields.add(safe(name) + ":" + type(item.get(name)));
    }
    return String.join(",", fields);
  }

  private static String type(JsonNode value) {
    if (value.isIntegralNumber()) {
      return "entero";
    }
    return value.isNumber() ? "decimal" : value.getNodeType().toString().toLowerCase(java.util.Locale.ROOT);
  }

  private static List<String> keys(JsonNode root) {
    List<String> keys = new ArrayList<>();
    Iterator<String> names = root.fieldNames();
    while (names.hasNext() && keys.size() < MAX_KEYS) {
      keys.add(safe(names.next()));
    }
    return keys;
  }

  /** Una clave arbitraria del modelo solo se muestra si parece un identificador.
   * @param name clave tal como la devolvió el modelo
   * @return la clave si es un identificador corto, o {@code ?} */
  private static String safe(String name) {
    return name.length() <= MAX_KEY_LENGTH && name.matches("[A-Za-z0-9_]+") ? name : "?";
  }
}
