package ar.edu.utn.frc.tup.piv.llm.provider.spi;

/** A tool the model may ask the caller to run.
 * @param name tool name, unique within one request
 * @param description what the tool does, shown to the model
 * @param parametersJsonSchema JSON Schema of the arguments object, as a JSON string; may be {@code null} */
@SuppressWarnings("PMD.CommentSize")
public record ToolDefinition(String name, String description, String parametersJsonSchema) {
  /** Schema used when the tool takes no arguments. */
  public static final String EMPTY_OBJECT_SCHEMA = "{\"type\":\"object\",\"properties\":{}}";

  /** Rejects a tool without a name. */
  public ToolDefinition {
    if (name == null || name.isBlank()) {
      throw new IllegalArgumentException("A tool needs a name");
    }
    if (parametersJsonSchema == null || parametersJsonSchema.isBlank()) {
      parametersJsonSchema = EMPTY_OBJECT_SCHEMA;
    }
  }
}
