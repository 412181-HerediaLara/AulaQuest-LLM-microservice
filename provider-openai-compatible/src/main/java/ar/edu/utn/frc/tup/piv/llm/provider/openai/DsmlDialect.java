package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolCall;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** DeepSeek DSML: invoke blocks with typed parameters. */
final class DsmlDialect implements MarkupDialect {
  /** Pipe as emitted by the model: fullwidth (U+FF5C) or ASCII. */
  private static final String PIPE = "[｜|]";
  /** Prefix of every DSML tag. */
  private static final String OPEN = "<" + PIPE + "DSML" + PIPE;
  /** Prefix of every DSML closing tag. */
  private static final String CLOSE = "</" + PIPE + "DSML" + PIPE;
  /** One invoke block: tool name and body. */
  private static final Pattern INVOKE = Pattern.compile(
      OPEN + "invoke\\s+name=\"([^\"]+)\"\\s*>(.*?)" + CLOSE + "invoke>",
      Pattern.DOTALL);
  /** One parameter: name, optional string flag and value. */
  private static final Pattern PARAM = Pattern.compile(
      OPEN + "parameter\\s+name=\"([^\"]+)\"(?:\\s+string=\"(true|false)\")?"
          + "\\s*>(.*?)" + CLOSE + "parameter>", Pattern.DOTALL);
  /** Opening or closing function_calls wrapper. */
  private static final Pattern WRAPPER = Pattern.compile(
      "</?" + PIPE + "DSML" + PIPE + "function_calls\\s*>");
  /** Group of the invoke match that holds the tool name. */
  private static final int TOOL = 1;
  /** Group of the invoke match that holds the body. */
  private static final int BODY = 2;
  /** Group of the parameter match that holds the name. */
  private static final int NAME = 1;
  /** Group of the parameter match that holds the string flag. */
  private static final int STRING_FLAG = 2;
  /** Group of the parameter match that holds the value. */
  private static final int VALUE = 3;

  /** Builds and writes the argument objects. */
  private final ObjectMapper json;
  /** Produces the id of each call. */
  private final Supplier<String> ids;

  DsmlDialect(ObjectMapper jsonParam, Supplier<String> idsParam) {
    this.json = jsonParam;
    this.ids = idsParam;
  }

  @Override
  public List<ToolCall> parse(String tail, Set<String> offered) throws JsonProcessingException {
    List<ToolCall> calls = new ArrayList<>();
    Matcher invoke = INVOKE.matcher(tail);
    while (invoke.find()) {
      MarkupDialect.requireOffered(invoke.group(TOOL), offered);
      calls.add(new ToolCall(ids.get(), invoke.group(TOOL), arguments(invoke.group(BODY))));
    }
    String outside = INVOKE.matcher(tail).replaceAll("");
    MarkupDialect.requireClosedWrappers(WRAPPER.matcher(outside), tag -> !tag.startsWith("</"));
    MarkupDialect.requireBlank(WRAPPER.matcher(outside).replaceAll(""));
    return calls;
  }

  // string="true" (or no flag) is a raw string; string="false" is a JSON value.
  private String arguments(String body) throws JsonProcessingException {
    ObjectNode arguments = json.createObjectNode();
    Matcher param = PARAM.matcher(body);
    while (param.find()) {
      boolean raw = !"false".equals(param.group(STRING_FLAG));
      arguments.set(param.group(NAME), raw
          ? json.getNodeFactory().textNode(param.group(VALUE))
          : json.readTree(param.group(VALUE).strip()));
    }
    MarkupDialect.requireBlank(PARAM.matcher(body).replaceAll(""));
    return json.writeValueAsString(arguments);
  }
}
