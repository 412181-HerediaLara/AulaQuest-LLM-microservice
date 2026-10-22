package ar.edu.utn.frc.tup.piv.llm.domain.inference;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Set;

/** Chequeos de los valores de cada palabra clave soportada: tipos, límites
 * numéricos, dialecto de {@code $schema} y sintaxis de {@code pattern}. */
final class SchemaValueChecks {
  /** Tipos admitidos. */
  static final Set<String> TYPES = Set.of("object", "array", "string", "integer", "boolean");
  /** Único dialecto aceptado en {@code $schema}, que es solo una anotación. */
  static final String DRAFT_2020_12 = "https://json-schema.org/draft/2020-12/schema";

  private SchemaValueChecks() {
  }

  /** @param schema esquema de un nivel
   * @param pointer ruta del esquema, para el error */
  static void check(JsonNode schema, String pointer) {
    JsonNode type = schema.get("type");
    if (type != null && (!type.isTextual() || !TYPES.contains(type.asText()))) {
      throw new UnsupportedSchemaException(pointer, "type not supported");
    }
    JsonNode additional = schema.get("additionalProperties");
    if (additional != null && !additional.isBoolean()) {
      throw new UnsupportedSchemaException(pointer, "additionalProperties must be a boolean");
    }
    numbers(schema, pointer);
    text(schema, pointer);
  }

  private static void numbers(JsonNode schema, String pointer) {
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

  private static void text(JsonNode schema, String pointer) {
    JsonNode dialect = schema.get("$schema");
    if (dialect != null && (!dialect.isTextual() || !DRAFT_2020_12.equals(dialect.asText()))) {
      throw new UnsupportedSchemaException(pointer, "$schema must be " + DRAFT_2020_12);
    }
    JsonNode pattern = schema.get("pattern");
    if (pattern != null) {
      if (!pattern.isTextual()) {
        throw new UnsupportedSchemaException(pointer, "pattern must be a string");
      }
      SchemaPatterns.compile(pattern.asText(), pointer);
    }
  }
}
