package ar.edu.utn.frc.tup.piv.llm.domain.inference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;

/** {@code pattern} en la sintaxis común ECMA-262/Java y {@code $schema} 2020-12
 * como anotación; un patrón catastrófico corta por el tope de pasos. */
class SchemaPatternsTest {
  private final ObjectMapper mapper = new ObjectMapper();

  private JsonNode json(String text) throws Exception {
    return mapper.readTree(text);
  }

  @Test
  void aCommonPatternAndTheDraft202012AnnotationAreAccepted() throws Exception {
    var schema = json("{\"$schema\":\"https://json-schema.org/draft/2020-12/schema\",\"type\":\"object\","
        + "\"properties\":{\"code\":{\"type\":\"string\",\"pattern\":\"^[A-Z]{2}\\\\d+$\"},"
        + "\"word\":{\"type\":\"string\",\"pattern\":\"(?<word>ok|bien)\"}}}");

    assertThatCode(() -> OutputSchemaSupport.requireSupported(schema)).doesNotThrowAnyException();
    assertThat(OutputSchemaValidator.validate(schema, json("{\"code\":\"AB12\",\"word\":\"está bien\"}"))).isEmpty();
    assertThat(OutputSchemaValidator.validate(schema, json("{\"code\":\"ab12\",\"word\":\"no\"}")))
        .containsExactlyInAnyOrder(new SchemaViolation("/code", "does not match pattern"),
            new SchemaViolation("/word", "does not match pattern"));
  }

  @Test
  void thePatternIsNotAnchoredAndOnlyAppliesToStrings() throws Exception {
    var schema = json("{\"pattern\":\"b\"}");

    assertThat(OutputSchemaValidator.validate(schema, json("\"abc\""))).isEmpty();
    assertThat(OutputSchemaValidator.validate(schema, json("3"))).isEmpty();
  }

  @Test
  void syntaxOutsideTheCommonSubsetIsRejected() {
    for (String bad : List.of("(?<=a)b", "(?<!a)b", "(a)\\1", "(?<n>a)\\k<n>", "(?>a)", "a++", "a*+", "a?+",
        "a{2}+", "\\Qa\\E", "\\Aa", "a\\z", "a\\Z", "\\Ga", "\\R", "\\X", "\\h", "\\v", "(?i)a", "(?i:a)",
        "\\p{L}", "[a", "", "a".repeat(257))) {
      assertThatThrownBy(() -> SchemaPatterns.compile(bad, "/x")).as(bad).isInstanceOf(UnsupportedSchemaException.class);
    }
  }

  @Test
  void aWrongDialectOrANonTextPatternIsRejected() {
    for (String bad : List.of("{\"$schema\":\"http://json-schema.org/draft-07/schema#\"}", "{\"$schema\":1}",
        "{\"pattern\":1}", "{\"properties\":{\"x\":{\"pattern\":\"(?<=a)\"}}}")) {
      assertThatThrownBy(() -> OutputSchemaSupport.requireSupported(json(bad))).as(bad)
          .isInstanceOf(UnsupportedSchemaException.class);
    }
  }

  @Test
  void aPatternThatReadsTooMuchStopsAtTheStepLimitAndCountsAsBroken() throws Exception {
    // a*b sin ninguna b relee el texto desde cada posición: cuadrático, supera el tope.
    String input = "a".repeat(5000);
    var pattern = SchemaPatterns.compile("a*b", "");

    assertThat(SchemaPatterns.find(pattern, input)).isEqualTo(SchemaPatterns.Result.TOO_COMPLEX);
    assertThat(OutputSchemaValidator.validate(json("{\"pattern\":\"a*b\"}"), mapper.valueToTree(input)))
        .containsExactly(new SchemaViolation("", "pattern evaluation exceeded its limit"));
    assertThat(SchemaPatterns.find(pattern, "aab")).isEqualTo(SchemaPatterns.Result.MATCHES);
  }
}
