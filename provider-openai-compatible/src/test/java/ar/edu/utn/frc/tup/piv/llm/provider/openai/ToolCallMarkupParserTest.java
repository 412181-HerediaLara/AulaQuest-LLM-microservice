package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ar.edu.utn.frc.tup.piv.llm.provider.openai.ToolCallMarkupParser.Outcome;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ToolCallMarkupParserTest {
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final Set<String> TOOLS = Set.of("apply_patch", "read_file");

  private static ToolCallMarkupParser parser() {
    AtomicInteger n = new AtomicInteger();
    return new ToolCallMarkupParser(JSON, () -> "call_" + n.incrementAndGet());
  }

  /** Real leak from production (CODE_AGENT on deepseek-v4.1-flash). */
  private static final String INCIDENT = """
      <｜DSML｜function_calls>
      <｜DSML｜invoke name="apply_patch">
      <｜DSML｜parameter name="patch" string="true">*** Begin Patch
      *** Update File: components/csharp-backend/src/Exercise/Students/StudentService.cs
      @@
      -  return null;
      +  return students;
      *** End Patch</｜DSML｜parameter>
      </｜DSML｜invoke>
      </｜DSML｜function_calls>""";

  @Test
  void incidentFixtureBecomesOneApplyPatchCall() throws Exception {
    var result = parser().parse(INCIDENT, TOOLS);
    assertEquals(Outcome.PARSED, result.outcome());
    assertEquals("", result.prose());
    assertEquals(1, result.calls().size());
    var call = result.calls().get(0);
    assertEquals("call_1", call.id());
    assertEquals("apply_patch", call.name());
    String patch = JSON.readTree(call.argumentsJson()).path("patch").asText();
    assertTrue(patch.startsWith("*** Begin Patch\n*** Update File: components/"));
    assertTrue(patch.endsWith("*** End Patch"));
    assertEquals(ToolCallMarkupParser.DSML, result.dialect());
  }

  @Test
  void proseBeforeMarkupIsKept() {
    var result = parser().parse("I will patch the file now.\n\n" + INCIDENT, TOOLS);
    assertEquals(Outcome.PARSED, result.outcome());
    assertEquals("I will patch the file now.", result.prose());
  }

  @Test
  void multipleCallsKeepOrderAndGetDistinctIds() {
    String markup = """
        <｜DSML｜function_calls>
        <｜DSML｜invoke name="read_file"><｜DSML｜parameter name="path" string="true">a.cs</｜DSML｜parameter></｜DSML｜invoke>
        <｜DSML｜invoke name="read_file"><｜DSML｜parameter name="path" string="true">b.cs</｜DSML｜parameter></｜DSML｜invoke>
        </｜DSML｜function_calls>""";
    var result = parser().parse(markup, TOOLS);
    assertEquals(2, result.calls().size());
    assertEquals("{\"path\":\"a.cs\"}", result.calls().get(0).argumentsJson());
    assertEquals("{\"path\":\"b.cs\"}", result.calls().get(1).argumentsJson());
    assertEquals("call_2", result.calls().get(1).id());
  }

  @Test
  void stringFalseParameterIsParsedAsJson() {
    String markup = """
        <｜DSML｜function_calls><｜DSML｜invoke name="read_file">
        <｜DSML｜parameter name="lines" string="false">[1, 2, 3]</｜DSML｜parameter>
        <｜DSML｜parameter name="limit" string="false">10</｜DSML｜parameter>
        <｜DSML｜parameter name="path" string="true">10</｜DSML｜parameter>
        </｜DSML｜invoke></｜DSML｜function_calls>""";
    var result = parser().parse(markup, TOOLS);
    assertEquals(Outcome.PARSED, result.outcome());
    assertEquals("{\"lines\":[1,2,3],\"limit\":10,\"path\":\"10\"}", result.calls().get(0).argumentsJson());
  }

  @Test
  void asciiPipeVariantIsAccepted() {
    var result = parser().parse(
        "<|DSML|invoke name=\"read_file\"><|DSML|parameter name=\"path\" string=\"true\">x</|DSML|parameter></|DSML|invoke>",
        TOOLS);
    assertEquals(Outcome.PARSED, result.outcome());
  }

  @Test
  void legacyDeepSeekTokenFormIsParsed() {
    String markup = "Reading.<｜tool▁calls▁begin｜><｜tool▁call▁begin｜>function<｜tool▁sep｜>read_file\n"
        + "```json\n{\"path\": \"a.cs\"}\n```<｜tool▁call▁end｜>"
        + "<｜tool▁call▁begin｜>function<｜tool▁sep｜>read_file\n```json\n{\"path\":\"b.cs\"}\n```<｜tool▁call▁end｜>"
        + "<｜tool▁calls▁end｜>";
    var result = parser().parse(markup, TOOLS);
    assertEquals(Outcome.PARSED, result.outcome());
    assertEquals("Reading.", result.prose());
    assertEquals(2, result.calls().size());
    assertEquals("{\"path\":\"b.cs\"}", result.calls().get(1).argumentsJson());
    assertEquals(ToolCallMarkupParser.DEEPSEEK_TOKENS, result.dialect());
  }

  @Test
  void hermesFormAcceptsObjectOrStringArguments() {
    String markup = "<tool_call>{\"name\":\"read_file\",\"arguments\":{\"path\":\"a.cs\"}}</tool_call>\n"
        + "<tool_call>\n{\"name\":\"read_file\",\"arguments\":\"{\\\"path\\\":\\\"b.cs\\\"}\"}\n</tool_call>";
    var result = parser().parse(markup, TOOLS);
    assertEquals(Outcome.PARSED, result.outcome());
    assertEquals("{\"path\":\"a.cs\"}", result.calls().get(0).argumentsJson());
    assertEquals("{\"path\":\"b.cs\"}", result.calls().get(1).argumentsJson());
    assertEquals(ToolCallMarkupParser.HERMES, result.dialect());
  }

  @Test
  void truncatedMarkupIsUnparsed() {
    String cut = INCIDENT.substring(0, INCIDENT.indexOf("*** End Patch"));
    var result = parser().parse("Patching.\n" + cut, TOOLS);
    assertEquals(Outcome.UNPARSED, result.outcome());
    assertEquals("Patching.", result.prose());
    assertTrue(result.calls().isEmpty());
  }

  @Test
  void truncatedAfterFirstInvokeButMidSecondIsUnparsed() {
    String markup = "<｜DSML｜function_calls><｜DSML｜invoke name=\"read_file\">"
        + "<｜DSML｜parameter name=\"path\" string=\"true\">a</｜DSML｜parameter></｜DSML｜invoke>"
        + "<｜DSML｜invoke name=\"read_file\"><｜DSML｜parameter name=\"path\" string=\"tr";
    assertEquals(Outcome.UNPARSED, parser().parse(markup, TOOLS).outcome());
  }

  @Test
  void anOpenedDsmlWrapperWithoutItsClosingTagIsUnparsedEvenAfterACompleteInvoke() {
    String markup = "<｜DSML｜function_calls><｜DSML｜invoke name=\"read_file\">"
        + "<｜DSML｜parameter name=\"path\" string=\"true\">a</｜DSML｜parameter></｜DSML｜invoke>";
    var result = parser().parse(markup, TOOLS);
    assertEquals(Outcome.UNPARSED, result.outcome());
    assertTrue(result.calls().isEmpty());
  }

  @Test
  void aDsmlClosingWrapperBeforeTheOpeningOneIsUnparsed() {
    String markup = "</｜DSML｜function_calls><｜DSML｜function_calls>"
        + "<｜DSML｜invoke name=\"read_file\"></｜DSML｜invoke>";
    assertEquals(Outcome.UNPARSED, parser().parse(markup, TOOLS).outcome());
  }

  @Test
  void aTokenBatchWithoutItsEndTokenIsUnparsedEvenAfterCompleteCalls() {
    String markup = "<｜tool▁calls▁begin｜><｜tool▁call▁begin｜>function<｜tool▁sep｜>read_file\n"
        + "```json\n{\"path\":\"a.cs\"}\n```<｜tool▁call▁end｜>";
    var result = parser().parse(markup, TOOLS);
    assertEquals(Outcome.UNPARSED, result.outcome());
    assertTrue(result.calls().isEmpty());
  }

  @Test
  void aHermesBatchCutInsideASecondBlockIsUnparsedAndTheFirstCallIsNotExecuted() {
    String markup = "<tool_call>{\"name\":\"read_file\",\"arguments\":{\"path\":\"a.cs\"}}</tool_call>\n"
        + "<tool_call>{\"name\":\"read_file\",\"arguments\":{\"path\":\"b.cs\"}}";
    var result = parser().parse(markup, TOOLS);
    assertEquals(Outcome.UNPARSED, result.outcome());
    assertTrue(result.calls().isEmpty());
  }

  @Test
  void invalidJsonInStringFalseParameterIsUnparsed() {
    String markup = "<｜DSML｜invoke name=\"read_file\"><｜DSML｜parameter name=\"n\" string=\"false\">{oops"
        + "</｜DSML｜parameter></｜DSML｜invoke>";
    assertEquals(Outcome.UNPARSED, parser().parse(markup, TOOLS).outcome());
  }

  @Test
  void malformedHermesAndTokenJsonAreUnparsed() {
    assertEquals(Outcome.UNPARSED, parser().parse("<tool_call>{not json}</tool_call>", TOOLS).outcome());
    assertEquals(Outcome.UNPARSED, parser().parse("<tool_call>{\"name\":\"read_file\"", TOOLS).outcome());
    assertEquals(Outcome.UNPARSED, parser().parse(
        "<｜tool▁call▁begin｜>function<｜tool▁sep｜>read_file\n```json\n[1]\n```<｜tool▁call▁end｜>", TOOLS).outcome());
  }

  @Test
  void unknownToolNameIsUnparsedEvenIfOthersAreKnown() {
    String markup = "<｜DSML｜function_calls>"
        + "<｜DSML｜invoke name=\"read_file\"></｜DSML｜invoke>"
        + "<｜DSML｜invoke name=\"rm_rf\"></｜DSML｜invoke></｜DSML｜function_calls>";
    var result = parser().parse(markup, TOOLS);
    assertEquals(Outcome.UNPARSED, result.outcome());
    assertTrue(result.calls().isEmpty());
  }

  @Test
  void textAfterTheMarkupIsUnparsed() {
    assertEquals(Outcome.UNPARSED, parser().parse(INCIDENT + "\nDone, anything else?", TOOLS).outcome());
  }

  @Test
  void markupIsUntouchedWhenNoToolWasOffered() {
    var none = parser().parse(INCIDENT, Set.of());
    assertEquals(Outcome.NONE, none.outcome());
    assertEquals(INCIDENT, none.prose());
    assertEquals(Outcome.NONE, parser().parse(INCIDENT, null).outcome());
  }

  @Test
  void plainTextAndNullAreUntouched() {
    assertEquals(Outcome.NONE, parser().parse("just an answer with <b>html</b>", TOOLS).outcome());
    assertEquals("", parser().parse(null, TOOLS).prose());
  }

  @Test
  void defaultIdsAreUniqueAndPrefixed() {
    var first = new ToolCallMarkupParser(JSON).parse(INCIDENT, TOOLS).calls().get(0).id();
    var second = new ToolCallMarkupParser(JSON).parse(INCIDENT, TOOLS).calls().get(0).id();
    assertTrue(first.startsWith("call_"));
    assertTrue(!first.equals(second));
  }

  @Test
  void markerStartAndPartialHoldBack() {
    assertEquals(3, ToolCallMarkupParser.markerStart("ab <tool_call>"));
    assertEquals(-1, ToolCallMarkupParser.markerStart("nothing"));
    assertEquals(5, ToolCallMarkupParser.partialMarkerStart("hello<｜DS"));
    assertEquals(5, ToolCallMarkupParser.partialMarkerStart("hello<tool"));
    assertEquals(-1, ToolCallMarkupParser.partialMarkerStart("hello <b>"));
    assertEquals(-1, ToolCallMarkupParser.partialMarkerStart("done"));
  }
}
