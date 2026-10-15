package ar.edu.utn.frc.tup.piv.llm.domain.evaluation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Set;
import org.junit.jupiter.api.Test;

class StructuredResponseParserTest {
  private static final String HASH = "a".repeat(64);
  private static final Set<String> UNITS = Set.of("AUTONOMY", "AUTONOMY/PLANIFICATION");
  @Test
  void acceptsCompleteExactResponse() {
    var result = StructuredResponseParser.parse(valid(), HASH, UNITS);
    assertThat(result.scores()).containsExactlyInAnyOrderEntriesOf(
        java.util.Map.of("AUTONOMY", 74, "AUTONOMY/PLANIFICATION", 70));
  }

  @Test
  void rejectsTruncatedAndMalformedJsonWithoutEchoingBody() {
    assertCode("MODEL_RESPONSE_TRUNCATED", "{\"schemaVersion\":\"1.0\"");
    assertCode("MODEL_RESPONSE_MALFORMED", "{not-json}");
  }

  @Test
  void rejectsMissingFieldsAndUnits() {
    assertCode("MODEL_RESPONSE_FIELD_MISSING", "{}");
    assertCode("MODEL_RESPONSE_FIELD_MISSING",
        response("[{\"unitId\":\"AUTONOMY\",\"score\":74}]"));
  }

  @Test
  void rejectsWrongTypesUnknownPropertiesAndEmbeddedJson() {
    assertCode("MODEL_RESPONSE_TYPE_INVALID", response("[{\"unitId\":7,\"score\":74}]"));
    assertCode("MODEL_RESPONSE_TYPE_INVALID", response("[{\"unitId\":\"AUTONOMY\",\"score\":74.0}]"));
    assertCode("MODEL_RESPONSE_TYPE_INVALID", valid().replace("\"scores\"", "\"unexpected\":true,\"scores\""));
    assertCode("MODEL_RESPONSE_EMBEDDED_JSON", "result: " + valid());
    assertCode("MODEL_RESPONSE_EMBEDDED_JSON", valid() + " trailing text");
  }

  @Test
  void rejectsSchemaProfileUnknownRangeAndDuplicateUnits() {
    assertCode("MODEL_RESPONSE_SCHEMA_MISMATCH", valid().replace("1.0", "2.0"));
    assertCode("MODEL_RESPONSE_PROFILE_MISMATCH", valid().replace(HASH, "b".repeat(64)));
    assertCode("MODEL_RESPONSE_UNIT_UNKNOWN", response("[{\"unitId\":\"OTHER\",\"score\":74}]"));
    assertCode("MODEL_RESPONSE_SCORE_OUT_OF_RANGE", response("[{\"unitId\":\"AUTONOMY\",\"score\":101},{\"unitId\":\"AUTONOMY/PLANIFICATION\",\"score\":70}]"));
    assertCode("MODEL_RESPONSE_SCORE_DUPLICATED", response("[{\"unitId\":\"AUTONOMY\",\"score\":74},{\"unitId\":\"AUTONOMY\",\"score\":70}]"));
  }

  private void assertCode(String code, String input) {
    assertThatThrownBy(() -> StructuredResponseParser.parse(input, HASH, UNITS))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage(code)
        .hasMessageNotContaining(input);
  }

  private static String valid() {
    return response("[{\"unitId\":\"AUTONOMY\",\"score\":74},"
        + "{\"unitId\":\"AUTONOMY/PLANIFICATION\",\"score\":70}]");
  }

  private static String response(String scores) {
    return "{\"schemaVersion\":\"1.0\",\"profileHash\":\"" + HASH
        + "\",\"scores\":" + scores + "}";
  }
}
