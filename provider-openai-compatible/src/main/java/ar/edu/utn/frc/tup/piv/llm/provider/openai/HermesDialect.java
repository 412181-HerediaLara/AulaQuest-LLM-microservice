package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolCall;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Qwen/Hermes: a JSON object between tool_call tags. */
final class HermesDialect implements MarkupDialect {
  /** One tool_call block: its JSON body. */
  private static final Pattern CALL = Pattern.compile(
      "<tool_call>\\s*(.*?)\\s*</tool_call>", Pattern.DOTALL);

  /** Reads and writes the argument objects. */
  private final ObjectMapper json;
  /** Produces the id of each call. */
  private final Supplier<String> ids;

  HermesDialect(ObjectMapper jsonParam, Supplier<String> idsParam) {
    this.json = jsonParam;
    this.ids = idsParam;
  }

  @Override
  public List<ToolCall> parse(String tail, Set<String> offered) throws JsonProcessingException {
    List<ToolCall> calls = new ArrayList<>();
    Matcher call = CALL.matcher(tail);
    while (call.find()) {
      JsonNode node = json.readTree(call.group(1));
      String name = node.path("name").asText(null);
      JsonNode arguments = arguments(node);
      if (name == null || !arguments.isObject()) {
        throw new IllegalArgumentException("invalid tool_call");
      }
      MarkupDialect.requireOffered(name, offered);
      calls.add(new ToolCall(ids.get(), name, json.writeValueAsString(arguments)));
    }
    MarkupDialect.requireBlank(CALL.matcher(tail).replaceAll(""));
    return calls;
  }

  // Object, or a string holding one; "parameters" is accepted as an alias.
  private JsonNode arguments(JsonNode node) throws JsonProcessingException {
    JsonNode arguments = node.has("arguments") ? node.get("arguments") : node.path("parameters");
    if (arguments.isTextual()) {
      return json.readTree(arguments.asText());
    }
    return arguments.isMissingNode() || arguments.isNull() ? json.createObjectNode() : arguments;
  }
}
