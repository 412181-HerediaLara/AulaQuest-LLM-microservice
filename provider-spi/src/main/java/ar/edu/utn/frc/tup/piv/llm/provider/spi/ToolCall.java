package ar.edu.utn.frc.tup.piv.llm.provider.spi;

/** A tool invocation requested by the model.
 * @param id identifier the result has to be matched against
 * @param name tool name
 * @param argumentsJson arguments as a JSON object string */
public record ToolCall(String id, String name, String argumentsJson) {
  /** Arguments used when the provider sent none. */
  public static final String NO_ARGUMENTS = "{}";

  /** Normalizes missing arguments to an empty object. */
  public ToolCall {
    if (argumentsJson == null || argumentsJson.isBlank()) {
      argumentsJson = NO_ARGUMENTS;
    }
  }
}
