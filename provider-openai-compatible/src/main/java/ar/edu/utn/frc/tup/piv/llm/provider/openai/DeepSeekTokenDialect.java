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

/** Older DeepSeek form: special tokens around a fenced JSON block. */
final class DeepSeekTokenDialect implements MarkupDialect {
  /** One call: tool name and JSON arguments. */
  private static final Pattern CALL = Pattern.compile(
      "<｜tool▁call▁begin｜>\\s*function<｜tool▁sep｜>\\s*([^\\s`]+)\\s*"
          + "```(?:json)?\\s*(.*?)\\s*```\\s*<｜tool▁call▁end｜>",
      Pattern.DOTALL);
  /** Begin and end tokens of the batch. */
  private static final Pattern BATCH = Pattern.compile("<｜tool▁calls▁(?:begin|end)｜>");
  /** Wrapper tokens around the calls. */
  private static final Pattern WRAPPER = Pattern.compile(
      BATCH.pattern() + "|<｜end▁of▁sentence｜>");
  /** Group of the call match that holds the tool name. */
  private static final int TOOL = 1;
  /** Group of the call match that holds the arguments. */
  private static final int ARGUMENTS = 2;

  /** Reads and writes the argument objects. */
  private final ObjectMapper json;
  /** Produces the id of each call. */
  private final Supplier<String> ids;

  DeepSeekTokenDialect(ObjectMapper jsonParam, Supplier<String> idsParam) {
    this.json = jsonParam;
    this.ids = idsParam;
  }

  @Override
  public List<ToolCall> parse(String tail, Set<String> offered) throws JsonProcessingException {
    List<ToolCall> calls = new ArrayList<>();
    Matcher call = CALL.matcher(tail);
    while (call.find()) {
      JsonNode arguments = json.readTree(call.group(ARGUMENTS));
      if (!arguments.isObject()) {
        throw new IllegalArgumentException("arguments must be an object");
      }
      MarkupDialect.requireOffered(call.group(TOOL), offered);
      calls.add(new ToolCall(ids.get(), call.group(TOOL), json.writeValueAsString(arguments)));
    }
    String outside = CALL.matcher(tail).replaceAll("");
    MarkupDialect.requireClosedWrappers(BATCH.matcher(outside), tag -> tag.endsWith("begin｜>"));
    MarkupDialect.requireBlank(WRAPPER.matcher(outside).replaceAll(""));
    return calls;
  }
}
