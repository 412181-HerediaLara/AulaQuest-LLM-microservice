package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/** El parser de calibración conserva la compatibilidad sin aceptar notas ambiguas. */
class CalibrationProviderEvidenceTest {
  private static final String HASH = "a".repeat(64);
  private static final String ERROR = "La respuesta del proveedor no tiene el formato de evaluación requerido";
  private static final List<String> MODULAR = List.of("precision", "justificacion");
  private static final String STANDARD_SCORES = """
      [
        {"unitId":"autonomy","score":0},
        {"unitId":"clarity","score":1},
        {"unitId":"progression","score":50},
        {"unitId":"compliance","score":99},
        {"unitId":"efficiency","score":100}
      ]
      """;
  private static final String MODULAR_SCORES = """
      [{"unitId":"precision","score":95},{"unitId":"justificacion","score":30}]
      """;
  private final CalibrationScoreResponseParser parser = new CalibrationScoreResponseParser(new ObjectMapper());

  @ParameterizedTest
  @ValueSource(strings = {"4294967296", "4294967396", "-4294967296", "9223372036854775808", "2147483648"})
  void legacyInstitutionalRejectsAnIntegerThatWouldWrapToAnInRangeScore(String number) {
    String legacy = """
        {"AUTONOMY":%s,"CLARITY":85,"PROGRESSION":85,"COMPLIANCE":85,"EFFICIENCY":85}
        """.formatted(number);

    assertThatThrownBy(() -> parser.parseScores(legacy))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage(ERROR);
  }

  @ParameterizedTest
  @ValueSource(strings = {"4294967296", "4294967396", "-4294967296", "9223372036854775808", "2147483648"})
  void legacyModularRejectsAnIntegerThatWouldWrapToAnInRangeScore(String number) {
    String legacy = "{\"precision\":" + number + ",\"justificacion\":50}";

    assertThatThrownBy(() -> parser.parseScoresModular(legacy, MODULAR))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage(ERROR);
  }

  @ParameterizedTest
  @ValueSource(ints = {0, 1, 50, 99, 100})
  void theLegacyRangeStillAcceptsAllBoundaryScores(int value) {
    String legacy = """
        {"AUTONOMY":%1$d,"clarity":%1$d,"progression":%1$d,"compliance":%1$d,"efficiency":%1$d}
        """.formatted(value);

    assertThat(parser.parseScores(legacy)).hasSize(5).allSatisfy((dimension, score) ->
        assertThat(score).isEqualTo(value));
    assertThat(parser.parseScoresModular("{\"precision\":" + value + ",\"justificacion\":50}", MODULAR))
        .containsEntry("precision", value);
  }

  @ParameterizedTest(name = "Calibración estándar rechaza: {0}")
  @MethodSource("duplicateInstitutional")
  void duplicateEvidenceCannotBeNormalizedBeforeStrictValidation(String label, String response) {
    assertThatThrownBy(() -> parser.parseScoresWithServerHash(response, HASH))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage(ERROR)
        .hasMessageNotContaining("synthetic-secret");
  }

  static Stream<Arguments> duplicateInstitutional() {
    String valid = envelope(STANDARD_SCORES);
    return Stream.of(
        Arguments.of("versión repetida", valid.replace("\"schemaVersion\":\"1.0\"",
            "\"schemaVersion\":\"2.0\",\"schemaVersion\":\"1.0\"")),
        Arguments.of("hash repetido", valid.replace("\"profileHash\":",
            "\"profileHash\":\"synthetic-secret\",\"profileHash\":")),
        Arguments.of("scores repetido", valid.replace("\"scores\":", "\"scores\":[],\"scores\":")),
        Arguments.of("puntaje repetido", valid.replace("\"score\":0", "\"score\":101,\"score\":0")),
        Arguments.of("unidad repetida en el objeto", valid.replace("\"unitId\":\"autonomy\"",
            "\"unitId\":\"otra\",\"unitId\":\"autonomy\"")),
        Arguments.of("duplicado dentro de un fence", "```json\n"
            + valid.replace("\"scores\":", "\"scores\":null,\"scores\":") + "\n```"));
  }

  @ParameterizedTest
  @MethodSource("duplicateModular")
  void theModularParserRejectsDuplicateKeysEvenWhenTheServerProvidesTheHash(String response) {
    assertThatThrownBy(() -> parser.parseScoresModularWithServerHash(response, MODULAR, HASH))
        .hasMessage(ERROR);
  }

  static Stream<String> duplicateModular() {
    String valid = envelope(MODULAR_SCORES);
    return Stream.of(
        valid.replace("\"score\":95", "\"score\":-1,\"score\":95"),
        valid.replace("\"unitId\":\"precision\"", "\"unitId\":null,\"unitId\":\"precision\""),
        valid.replace("\"scores\":", "\"scores\":{},\"scores\":"),
        "```json\n" + valid.replace("\"schemaVersion\":", "\"schemaVersion\":null,\"schemaVersion\":") + "\n```",
        "Resultado de calibración: " + valid.replace("\"score\":30", "\"score\":false,\"score\":30"));
  }

  @Test
  void legacyDuplicateDimensionDoesNotReplaceAnInvalidGrade() {
    String legacy = """
        {"AUTONOMY":101,"AUTONOMY":85,"CLARITY":85,"PROGRESSION":85,"COMPLIANCE":85,"EFFICIENCY":85}
        """;

    assertThatThrownBy(() -> parser.parseScores(legacy)).hasMessage(ERROR);
    assertThatThrownBy(() -> parser.parseScoresModular(
        "{\"precision\":101,\"precision\":50,\"justificacion\":90}", MODULAR)).hasMessage(ERROR);
  }

  @Test
  void usingTheServerHashDoesNotChangeAValidScore() {
    String reply = envelope(STANDARD_SCORES).replace(HASH, "truncated");

    assertThat(parser.parseScoresWithServerHash(reply, HASH)).containsExactlyInAnyOrderEntriesOf(Map.of(
        Dimension.AUTONOMY, 0,
        Dimension.CLARITY, 1,
        Dimension.PROGRESSION, 50,
        Dimension.COMPLIANCE, 99,
        Dimension.EFFICIENCY, 100));
  }

  @Test
  void validModularFencesRemainCompatible() {
    String reply = "```json\n" + envelope(MODULAR_SCORES) + "\n```";

    assertThat(parser.parseScoresModularWithServerHash(reply, MODULAR, HASH))
        .containsExactlyInAnyOrderEntriesOf(Map.of("precision", 95, "justificacion", 30));
  }

  @Test
  void anUnknownModularDimensionIsNotSilentlyDropped() {
    String reply = envelope(MODULAR_SCORES.replace("justificacion", "explanation"));

    assertThatThrownBy(() -> parser.parseScoresModularWithServerHash(reply, MODULAR, HASH))
        .hasMessage(ERROR);
  }

  @Test
  void serverHashStillRequiresTheExactEnvelopeSchema() {
    String reply = envelope(MODULAR_SCORES).replace("\"schemaVersion\":\"1.0\"", "\"schemaVersion\":1.0");

    assertThatThrownBy(() -> parser.parseScoresModularWithServerHash(reply, MODULAR, HASH))
        .hasMessage(ERROR);
  }

  private static String envelope(String scores) {
    return "{\"schemaVersion\":\"1.0\",\"profileHash\":\"" + HASH + "\",\"scores\":" + scores + "}";
  }
}
