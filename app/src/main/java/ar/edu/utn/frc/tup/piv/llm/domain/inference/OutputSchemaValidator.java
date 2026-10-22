package ar.edu.utn.frc.tup.piv.llm.domain.inference;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Valida la salida contra un esquema ya aceptado por {@link
 * OutputSchemaSupport}. No repara nada: junta todos los errores por ruta para
 * que el llamador decida si aprovecha las partes válidas. */
public final class OutputSchemaValidator {

  private OutputSchemaValidator() {
  }

  /** @param schema esquema soportado
   * @param value salida del modelo ya leída como JSON
   * @return errores por ruta; vacío si cumple */
  public static List<SchemaViolation> validate(JsonNode schema, JsonNode value) {
    List<SchemaViolation> violations = new ArrayList<>();
    visit(schema, value, "", violations);
    return List.copyOf(violations);
  }

  private static void visit(JsonNode schema, JsonNode value, String pointer, List<SchemaViolation> out) {
    String type = schema.path("type").asText(null);
    if (type != null && !matches(type, value)) {
      out.add(new SchemaViolation(pointer, "expected " + type));
      return;
    }
    checkEnum(schema, value, pointer, out);
    checkBounds(schema, value, pointer, out);
    checkPattern(schema, value, pointer, out);
    if (value.isObject()) {
      visitObject(schema, value, pointer, out);
    } else if (value.isArray() && schema.has("items")) {
      for (int i = 0; i < value.size(); i++) {
        visit(schema.get("items"), value.get(i), pointer + "/" + i, out);
      }
    }
  }

  private static void checkPattern(JsonNode schema, JsonNode value, String pointer, List<SchemaViolation> out) {
    if (!value.isTextual() || !schema.path("pattern").isTextual()) {
      return;
    }
    var result = SchemaPatterns.find(SchemaPatterns.compile(schema.get("pattern").asText(), pointer), value.asText());
    if (result == SchemaPatterns.Result.NO_MATCH) {
      out.add(new SchemaViolation(pointer, "does not match pattern"));
    } else if (result == SchemaPatterns.Result.TOO_COMPLEX) {
      out.add(new SchemaViolation(pointer, "pattern evaluation exceeded its limit"));
    }
  }

  private static boolean matches(String type, JsonNode value) {
    return switch (type) {
      case "object" -> value.isObject();
      case "array" -> value.isArray();
      case "string" -> value.isTextual();
      case "integer" -> value.isIntegralNumber();
      default -> value.isBoolean();
    };
  }

  private static void checkEnum(JsonNode schema, JsonNode value, String pointer, List<SchemaViolation> out) {
    JsonNode values = schema.get("enum");
    if (values == null) {
      return;
    }
    for (JsonNode allowed : values) {
      if (allowed.equals(value)) {
        return;
      }
    }
    out.add(new SchemaViolation(pointer, "value not in enum"));
  }

  private static void checkBounds(JsonNode schema, JsonNode value, String pointer, List<SchemaViolation> out) {
    if (value.isNumber()) {
      bound(schema, "minimum", value.decimalValue().compareTo(schema.path("minimum").decimalValue()) < 0, pointer, out);
      bound(schema, "maximum", value.decimalValue().compareTo(schema.path("maximum").decimalValue()) > 0, pointer, out);
    }
    int size = value.isTextual() ? value.asText().codePointCount(0, value.asText().length()) : value.size();
    String min = value.isTextual() ? "minLength" : "minItems";
    String max = value.isTextual() ? "maxLength" : "maxItems";
    if (value.isTextual() || value.isArray()) {
      bound(schema, min, size < schema.path(min).asInt(), pointer, out);
      bound(schema, max, size > schema.path(max).asInt(), pointer, out);
    }
  }

  private static void bound(JsonNode schema, String keyword, boolean broken, String pointer, List<SchemaViolation> out) {
    if (schema.has(keyword) && broken) {
      out.add(new SchemaViolation(pointer, "violates " + keyword + " " + schema.get(keyword).asText()));
    }
  }

  private static void visitObject(JsonNode schema, JsonNode value, String pointer, List<SchemaViolation> out) {
    JsonNode properties = schema.path("properties");
    for (JsonNode name : schema.path("required")) {
      if (!value.has(name.asText())) {
        out.add(new SchemaViolation(pointer + "/" + SchemaPointers.escape(name.asText()), "is required"));
      }
    }
    boolean closed = schema.path("additionalProperties").isBoolean() && !schema.get("additionalProperties").asBoolean();
    for (Map.Entry<String, JsonNode> entry : value.properties()) {
      String child = pointer + "/" + SchemaPointers.escape(entry.getKey());
      if (properties.has(entry.getKey())) {
        visit(properties.get(entry.getKey()), entry.getValue(), child, out);
      } else if (closed) {
        out.add(new SchemaViolation(child, "is not allowed"));
      }
    }
  }
}
