package ar.edu.utn.frc.tup.piv.llm.domain.inference;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Map;
import java.util.Set;

/** Subconjunto propio de JSON Schema que acepta la inferencia. Lo que no está
 * acá se rechaza (no se ignora): un esquema a medias validaría de menos. */
public final class OutputSchemaSupport {
  /** Palabras clave admitidas. */
  static final Set<String> KEYWORDS = Set.of("type", "properties", "required", "additionalProperties", "items",
      "enum", "minimum", "maximum", "minLength", "maxLength", "minItems", "maxItems", "title", "description");
  /** Tipos admitidos. */
  static final Set<String> TYPES = Set.of("object", "array", "string", "integer", "boolean");

  private OutputSchemaSupport() {
  }

  /** @param schema esquema pedido
   * @throws UnsupportedSchemaException con la primera ruta no soportada */
  public static void requireSupported(JsonNode schema) {
    check(schema, "");
  }

  private static void check(JsonNode schema, String pointer) {
    if (schema == null || !schema.isObject()) {
      throw new UnsupportedSchemaException(pointer, "a schema must be an object");
    }
    for (Map.Entry<String, JsonNode> entry : schema.properties()) {
      if (!KEYWORDS.contains(entry.getKey())) {
        throw new UnsupportedSchemaException(pointer, "keyword not supported: " + entry.getKey());
      }
    }
    JsonNode type = schema.get("type");
    if (type != null && (!type.isTextual() || !TYPES.contains(type.asText()))) {
      throw new UnsupportedSchemaException(pointer, "type not supported");
    }
    JsonNode additional = schema.get("additionalProperties");
    if (additional != null && !additional.isBoolean()) {
      throw new UnsupportedSchemaException(pointer, "additionalProperties must be a boolean");
    }
    checkNumbers(schema, pointer);
    checkChildren(schema, pointer);
  }

  private static void checkNumbers(JsonNode schema, String pointer) {
    for (String keyword : Set.of("minimum", "maximum")) {
      if (schema.has(keyword) && !schema.get(keyword).isNumber()) {
        throw new UnsupportedSchemaException(pointer, keyword + " must be a number");
      }
    }
    for (String keyword : Set.of("minLength", "maxLength", "minItems", "maxItems")) {
      JsonNode limit = schema.get(keyword);
      if (limit != null && (!limit.isIntegralNumber() || limit.asLong() < 0)) {
        throw new UnsupportedSchemaException(pointer, keyword + " must be a non-negative integer");
      }
    }
  }

  private static void checkChildren(JsonNode schema, String pointer) {
    JsonNode properties = schema.get("properties");
    if (properties != null) {
      if (!properties.isObject()) {
        throw new UnsupportedSchemaException(pointer, "properties must be an object");
      }
      for (Map.Entry<String, JsonNode> entry : properties.properties()) {
        check(entry.getValue(), pointer + "/properties/" + SchemaPointers.escape(entry.getKey()));
      }
    }
    JsonNode items = schema.get("items");
    if (items != null) {
      check(items, pointer + "/items");
    }
    JsonNode required = schema.get("required");
    if (required != null && (!required.isArray() || !allText(required))) {
      throw new UnsupportedSchemaException(pointer, "required must be an array of names");
    }
    JsonNode values = schema.get("enum");
    if (values != null && (!values.isArray() || values.isEmpty())) {
      throw new UnsupportedSchemaException(pointer, "enum must be a non-empty array");
    }
  }

  private static boolean allText(JsonNode array) {
    for (JsonNode item : array) {
      if (!item.isTextual()) {
        return false;
      }
    }
    return true;
  }
}
