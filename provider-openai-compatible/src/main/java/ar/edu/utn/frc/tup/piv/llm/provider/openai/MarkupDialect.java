package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolCall;
import com.fasterxml.jackson.core.JsonProcessingException;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;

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

  /** Every opened wrapper must be closed, in order, before the calls count: a batch
   * cut before its closing tag may be missing calls, so none of it is executed.
   * @param wrappers matcher over the wrapper tags found outside the calls
   * @param isOpening whether a matched tag opens the wrapper (otherwise it closes it)
   * @throws IllegalArgumentException if a wrapper is left open or closed before it opens */
  static void requireClosedWrappers(Matcher wrappers, Predicate<String> isOpening) {
    int open = 0;
    while (wrappers.find()) {
      open += isOpening.test(wrappers.group()) ? 1 : -1;
      if (open < 0) {
        throw new IllegalArgumentException("wrapper closed before it was opened");
      }
    }
    if (open != 0) {
      throw new IllegalArgumentException("truncated tool call batch");
    }
  }
}
