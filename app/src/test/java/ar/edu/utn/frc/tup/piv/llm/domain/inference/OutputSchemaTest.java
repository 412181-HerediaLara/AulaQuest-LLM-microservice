package ar.edu.utn.frc.tup.piv.llm.domain.inference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Subconjunto propio de JSON Schema: lo no soportado se rechaza y la salida
 * se valida entera, sin repararla, con errores por JSON pointer. */
class OutputSchemaTest {
  private static final String SCHEMA = """
      {"type":"object","title":"r","description":"d","additionalProperties":false,
       "required":["score","verdict","tags","a/b"],
       "properties":{
         "score":{"type":"integer","minimum":0,"maximum":100},
         "verdict":{"type":"string","enum":["OK","KO"],"minLength":2,"maxLength":2},
         "tags":{"type":"array","minItems":1,"maxItems":2,"items":{"type":"string"}},
         "a/b":{"type":"boolean"},
         "open":{"type":"object"}}}""";

  private final ObjectMapper mapper = new ObjectMapper();

  private JsonNode json(String text) throws Exception {
    return mapper.readTree(text);
  }

  private List<SchemaViolation> validate(String output) throws Exception {
    return OutputSchemaValidator.validate(json(SCHEMA), json(output));
  }

  @Test
  void aConformingOutputHasNoViolations() throws Exception {
    assertThatCode(() -> OutputSchemaSupport.requireSupported(json(SCHEMA))).doesNotThrowAnyException();

    assertThat(validate("{\"score\":50,\"verdict\":\"OK\",\"tags\":[\"x\"],\"a/b\":true,\"open\":{\"k\":1}}")).isEmpty();
  }

  @Test
  void everyBrokenRuleIsReportedByPath() throws Exception {
    var violations = validate("{\"score\":101,\"verdict\":\"MAYBE\",\"tags\":[1,\"y\",\"z\"],\"extra\":0}");

    assertThat(violations).extracting(SchemaViolation::pointer).containsExactlyInAnyOrder(
        "/a~1b", "/score", "/verdict", "/verdict", "/tags", "/tags/0", "/extra");
    assertThat(validate("{\"score\":-1,\"verdict\":\"O\",\"tags\":[],\"a/b\":\"no\"}"))
        .extracting(SchemaViolation::message)
        .contains("violates minimum 0", "violates minLength 2", "violates minItems 1", "expected boolean");
    assertThat(validate("[1]")).containsExactly(new SchemaViolation("", "expected object"));
    assertThat(validate("{\"score\":1.5,\"verdict\":\"OK\",\"tags\":[\"x\"],\"a/b\":true}"))
        .containsExactly(new SchemaViolation("/score", "expected integer"));
  }

  @Test
  void schemasWithoutTypeStillCheckWhatTheyDeclare() throws Exception {
    var schema = json("{\"enum\":[1,2]}");

    assertThat(OutputSchemaValidator.validate(schema, json("3"))).hasSize(1);
    assertThat(OutputSchemaValidator.validate(json("{\"items\":{\"type\":\"integer\"}}"), json("[1,\"x\"]")))
        .containsExactly(new SchemaViolation("/1", "expected integer"));
    assertThat(OutputSchemaValidator.validate(json("{\"type\":\"array\"}"), json("[1]"))).isEmpty();
  }

  @Test
  void anythingOutsideTheSubsetIsRejectedNotIgnored() {
    for (String bad : List.of("[]", "{\"type\":\"number\"}", "{\"type\":1}", "{\"oneOf\":[]}",
        "{\"additionalProperties\":{}}", "{\"properties\":[]}", "{\"properties\":{\"x\":{\"format\":\"date\"}}}",
        "{\"items\":{\"pattern\":\"x\"}}", "{\"required\":\"x\"}", "{\"required\":[1]}", "{\"enum\":[]}",
        "{\"enum\":1}", "{\"minimum\":\"0\"}", "{\"maxLength\":-1}", "{\"minItems\":1.5}")) {
      assertThatThrownBy(() -> OutputSchemaSupport.requireSupported(json(bad))).as(bad)
          .isInstanceOf(UnsupportedSchemaException.class);
    }
    assertThatThrownBy(() -> OutputSchemaSupport.requireSupported(null)).isInstanceOf(UnsupportedSchemaException.class);
    var nested = new UnsupportedSchemaException("/properties/x", "nope");
    assertThat(nested.pointer()).isEqualTo("/properties/x");
    assertThat(nested.getMessage()).isEqualTo("nope at /properties/x");
  }

  @Test
  void pointerTokensAreEscaped() {
    assertThat(SchemaPointers.escape("a~b/c")).isEqualTo("a~0b~1c");
  }
}
