package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolCall;
import com.fasterxml.jackson.core.JsonProcessingException;
import java.util.List;
import java.util.Set;

/** One way a model writes tool calls as text instead of tool_calls. */
interface MarkupDialect {
  /** Reads every call of the markup, from its first marker to the end.
   * @param tail content starting at the first marker
   * @param offered tool names the request offered
   * @return the calls, in order; empty when there is none
   * @throws JsonProcessingException if an argument is not valid JSON
   * @throws IllegalArgumentException if the markup is not usable */
  List<ToolCall> parse(String tail, Set<String> offered) throws JsonProcessingException;

  /** @param name tool name found in the markup
   * @param offered tool names the request offered
   * @throws IllegalArgumentException if the tool was not offered */
  static void requireOffered(String name, Set<String> offered) {
    if (!offered.contains(name)) {
      throw new IllegalArgumentException("tool was not offered");
    }
  }

  /** @param rest what is left after removing the recognised markup
   * @throws IllegalArgumentException if it is not blank */
  static void requireBlank(String rest) {
    if (!rest.isBlank()) {
      throw new IllegalArgumentException("unexpected text around tool calls");
    }
  }
}
