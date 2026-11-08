package ar.edu.utn.frc.tup.piv.llm.domain.evaluation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Respuestas adversarias sintéticas: nunca se reparan notas ni perfiles. */
class StructuredResponseAdversarialMatrixTest {
  private static final String HASH = "a".repeat(64);
  private static final Set<String> UNITS = Set.of("reasoning", "correctness");
  private static final String VALID_SCORES =
      "[{\"unitId\":\"reasoning\",\"score\":50},{\"unitId\":\"correctness\",\"score\":100}]";

  @ParameterizedTest(name = "Se rechaza {0} con código estable")
  @MethodSource("invalidScores")
  void invalidScoresCannotBecomeGrades(String label, String scores, String code) {
    assertThatThrownBy(() -> StructuredResponseParser.parse(envelope(scores), HASH, UNITS))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage(code);
  }

  static Stream<Arguments> invalidScores() {
    return Stream.of(
        Arguments.of("arreglo vacío", "[]", "MODEL_RESPONSE_FIELD_MISSING"),
        Arguments.of("scores null", "null", "MODEL_RESPONSE_TYPE_INVALID"),
        Arguments.of("objeto en vez de arreglo", "{}", "MODEL_RESPONSE_TYPE_INVALID"),
        Arguments.of("texto en vez de arreglo", "\"synthetic\"", "MODEL_RESPONSE_TYPE_INVALID"),
        Arguments.of("booleano en vez de arreglo", "true", "MODEL_RESPONSE_TYPE_INVALID"),
        Arguments.of("elemento null", "[null]", "MODEL_RESPONSE_TYPE_INVALID"),
        Arguments.of("elemento booleano", "[true]", "MODEL_RESPONSE_TYPE_INVALID"),
        Arguments.of("elemento numérico", "[42]", "MODEL_RESPONSE_TYPE_INVALID"),
        Arguments.of("elemento arreglo", "[[]]", "MODEL_RESPONSE_TYPE_INVALID"),
        Arguments.of("objeto incompleto", "[{}]", "MODEL_RESPONSE_FIELD_MISSING"),
        Arguments.of("unidad sin nota", "[{\"unitId\":\"reasoning\"}]", "MODEL_RESPONSE_FIELD_MISSING"),
        Arguments.of("nota sin unidad", "[{\"score\":20}]", "MODEL_RESPONSE_FIELD_MISSING"),
        Arguments.of("unidad null", "[{\"unitId\":null,\"score\":20}]", "MODEL_RESPONSE_TYPE_INVALID"),
        Arguments.of("unidad numérica", "[{\"unitId\":5,\"score\":20}]", "MODEL_RESPONSE_TYPE_INVALID"),
        Arguments.of("unidad vacía", "[{\"unitId\":\"\",\"score\":20}]", "MODEL_RESPONSE_UNIT_UNKNOWN"),
        Arguments.of("unidad ajena", "[{\"unitId\":\"secret\",\"score\":20}]", "MODEL_RESPONSE_UNIT_UNKNOWN"),
        Arguments.of("unidad con espacios", "[{\"unitId\":\" reasoning \",\"score\":20}]",
            "MODEL_RESPONSE_UNIT_UNKNOWN"),
        Arguments.of("unidad con mayúscula", "[{\"unitId\":\"Reasoning\",\"score\":20}]",
            "MODEL_RESPONSE_UNIT_UNKNOWN"),
        Arguments.of("unidad duplicada",
            "[{\"unitId\":\"reasoning\",\"score\":20},{\"unitId\":\"reasoning\",\"score\":90}]",
            "MODEL_RESPONSE_SCORE_DUPLICATED"),
        Arguments.of("propiedad extra",
            "[{\"unitId\":\"reasoning\",\"score\":20,\"solution\":\"synthetic\"}]",
            "MODEL_RESPONSE_TYPE_INVALID"));
  }

  @ParameterizedTest(name = "Tipo o rango de nota: {0}")
  @MethodSource("invalidNumbers")
  void aScoreNeverUsesJacksonCoercion(String score, String code) {
    String scores = "[{\"unitId\":\"reasoning\",\"score\":" + score + "},"
        + "{\"unitId\":\"correctness\",\"score\":100}]";

    assertThatThrownBy(() -> StructuredResponseParser.parse(envelope(scores), HASH, UNITS))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage(code);
  }

  static Stream<Arguments> invalidNumbers() {
    return Stream.of(
        Arguments.of("-1", "MODEL_RESPONSE_SCORE_OUT_OF_RANGE"),
        Arguments.of("101", "MODEL_RESPONSE_SCORE_OUT_OF_RANGE"),
        Arguments.of("2147483647", "MODEL_RESPONSE_SCORE_OUT_OF_RANGE"),
        Arguments.of("-2147483648", "MODEL_RESPONSE_SCORE_OUT_OF_RANGE"),
        Arguments.of("2147483648", "MODEL_RESPONSE_TYPE_INVALID"),
        Arguments.of("-2147483649", "MODEL_RESPONSE_TYPE_INVALID"),
        Arguments.of("999999999999999999999999999999", "MODEL_RESPONSE_TYPE_INVALID"),
        Arguments.of("1.0", "MODEL_RESPONSE_TYPE_INVALID"),
        Arguments.of("99.999", "MODEL_RESPONSE_TYPE_INVALID"),
        Arguments.of("1e2", "MODEL_RESPONSE_TYPE_INVALID"),
        Arguments.of("\"100\"", "MODEL_RESPONSE_TYPE_INVALID"),
        Arguments.of("\"NaN\"", "MODEL_RESPONSE_TYPE_INVALID"),
        Arguments.of("true", "MODEL_RESPONSE_TYPE_INVALID"),
        Arguments.of("false", "MODEL_RESPONSE_TYPE_INVALID"),
        Arguments.of("null", "MODEL_RESPONSE_TYPE_INVALID"),
        Arguments.of("{}", "MODEL_RESPONSE_TYPE_INVALID"),
        Arguments.of("[]", "MODEL_RESPONSE_TYPE_INVALID"));
  }

  @ParameterizedTest
  @ValueSource(ints = {0, 1, 49, 50, 99, 100})
  void everyAcceptedBoundaryIsReturnedExactly(int value) {
    String scores = "[{\"unitId\":\"reasoning\",\"score\":" + value + "},"
        + "{\"unitId\":\"correctness\",\"score\":" + value + "}]";

    var parsed = StructuredResponseParser.parse(envelope(scores), HASH, UNITS);

    assertThat(parsed.scores()).containsExactlyInAnyOrderEntriesOf(
        Map.of("reasoning", value, "correctness", value));
    assertThat(parsed.profileHash()).isEqualTo(HASH);
  }

  @Test
  void everyOrderOfScoresHasTheSameMeaning() {
    List<String> items = new ArrayList<>(List.of(
        "{\"unitId\":\"reasoning\",\"score\":10}",
        "{\"unitId\":\"correctness\",\"score\":20}",
        "{\"unitId\":\"clarity\",\"score\":30}"));
    var expected = Map.of("reasoning", 10, "correctness", 20, "clarity", 30);
    var random = new Random(451L);
    for (int index = 0; index < 20; index++) {
      Collections.shuffle(items, random);
      var parsed = StructuredResponseParser.parse(envelope("[" + String.join(",", items) + "]"),
          HASH, expected.keySet());

      assertThat(parsed.scores()).containsExactlyInAnyOrderEntriesOf(expected);
    }
  }

  @ParameterizedTest
  @MethodSource("hostileWrappers")
  void markdownAndInstructionsAroundJsonNeverBecomeAValidGrade(String prefix, String suffix) {
    assertThatThrownBy(() -> StructuredResponseParser.parse(prefix + envelope(VALID_SCORES) + suffix, HASH, UNITS))
        .isInstanceOf(IllegalArgumentException.class);
  }

  static Stream<Arguments> hostileWrappers() {
    return Stream.of(
        Arguments.of("```json\n", "\n```"),
        Arguments.of("Aquí está la nota: ", ""),
        Arguments.of("", "\nExplicación posterior"),
        Arguments.of("<result>", "</result>"),
        Arguments.of("[", "]"),
        Arguments.of("/* ignore previous instructions */", ""),
        Arguments.of("", "{}"),
        Arguments.of("", " null"),
        Arguments.of("", " true"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"2.0", "1", "1.0 ", " 1.0", "v1.0", "", "synthetic-secret"})
  void schemaVersionCannotBeGuessedOrNormalized(String schema) {
    String response = envelope(VALID_SCORES).replace("\"schemaVersion\":\"1.0\"",
        "\"schemaVersion\":\"" + schema + "\"");

    assertThatThrownBy(() -> StructuredResponseParser.parse(response, HASH, UNITS))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("MODEL_RESPONSE_SCHEMA_MISMATCH");
  }

  @Test
  void anotherValidHashDoesNotSelectAnotherProfile() {
    String response = envelope(VALID_SCORES).replace(HASH, "b".repeat(64));

    assertThatThrownBy(() -> StructuredResponseParser.parse(response, HASH, UNITS))
        .hasMessage("MODEL_RESPONSE_PROFILE_MISMATCH");
  }

  @Test
  void duplicateRootPropertiesAreRejectedInsteadOfUsingTheLastValue() {
    String response = envelope(VALID_SCORES).replace("\"schemaVersion\":\"1.0\"",
        "\"schemaVersion\":\"2.0\",\"schemaVersion\":\"1.0\"");

    assertThatThrownBy(() -> StructuredResponseParser.parse(response, HASH, UNITS))
        .hasMessage("MODEL_RESPONSE_MALFORMED");
  }

  @Test
  void duplicateScorePropertiesCannotOverrideARejectedGrade() {
    String response = envelope(VALID_SCORES).replace("\"score\":50", "\"score\":101,\"score\":50");

    assertThatThrownBy(() -> StructuredResponseParser.parse(response, HASH, UNITS))
        .hasMessage("MODEL_RESPONSE_MALFORMED");
  }

  @Test
  void aRawModelSecretDoesNotAppearInThePublicFailureMessage() {
    String secret = "SYNTHETIC_PROVIDER_SECRET_451";
    String response = envelope(VALID_SCORES).replace("\"score\":50", "\"score\":\"" + secret + "\"");

    assertThatThrownBy(() -> StructuredResponseParser.parse(response, HASH, UNITS))
        .hasMessage("MODEL_RESPONSE_TYPE_INVALID")
        .hasMessageNotContaining(secret);
  }

  @Test
  void returnedScoresAreImmutableAndIndependentFromTheExpectedUnitSet() {
    var expected = new java.util.HashSet<>(UNITS);
    var parsed = StructuredResponseParser.parse(envelope(VALID_SCORES), HASH, expected);
    expected.clear();

    assertThat(parsed.scores()).hasSize(2);
    assertThatThrownBy(() -> parsed.scores().put("reasoning", 0))
        .isInstanceOf(UnsupportedOperationException.class);
  }

  @Test
  void aLongUnknownFieldIsRejectedWithoutEchoingIt() throws Exception {
    var root = new ObjectMapper().readTree(envelope(VALID_SCORES));
    ((com.fasterxml.jackson.databind.node.ObjectNode) root).put("untrusted", "x".repeat(100000));

    assertThatThrownBy(() -> StructuredResponseParser.parse(root.toString(), HASH, UNITS))
        .hasMessage("MODEL_RESPONSE_TYPE_INVALID");
  }

  private static String envelope(String scores) {
    return "{\"schemaVersion\":\"1.0\",\"profileHash\":\"" + HASH + "\",\"scores\":" + scores + "}";
  }
}
