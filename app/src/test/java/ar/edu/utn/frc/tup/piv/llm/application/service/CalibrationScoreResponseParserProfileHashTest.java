package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution.CalibrationCase;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** En la calibración de curso el hash del perfil lo pone el servidor: el que
 * devuelve el modelo no decide si la respuesta es válida. */
class CalibrationScoreResponseParserProfileHashTest {
  private static final String PROFILE_HASH = "a".repeat(64);
  private static final String STANDARD_SCORES =
      "[{\"unitId\":\"autonomy\",\"score\":80},{\"unitId\":\"clarity\",\"score\":70},"
          + "{\"unitId\":\"progression\",\"score\":60},{\"unitId\":\"compliance\",\"score\":90},"
          + "{\"unitId\":\"efficiency\",\"score\":50}]";
  private static final String MODULAR_SCORES =
      "[{\"unitId\":\"dim1\",\"score\":75},{\"unitId\":\"dim2\",\"score\":100}]";
  private static final List<String> MODULAR_KEYS = List.of("dim1", "dim2");

  private final CalibrationEvaluationPrompts prompts =
      new CalibrationEvaluationPrompts(new ObjectMapper());

  @Test
  void standardResponseWithATruncatedHashIsAccepted() {
    // Caso real de prod: el modelo copió el hash con 59 caracteres.
    String reply = "{\"schemaVersion\":\"1.0\",\"profileHash\":\"" + "a".repeat(59)
        + "\",\"scores\":" + STANDARD_SCORES + "}";

    Map<Dimension, Integer> scores = prompts.parseScoresWithServerHash(reply, PROFILE_HASH);

    assertThat(scores).containsEntry(Dimension.AUTONOMY, 80).containsEntry(Dimension.EFFICIENCY, 50)
        .hasSize(Dimension.values().length);
  }

  @Test
  void standardResponseWithoutHashIsAccepted() {
    String reply = "{\"schemaVersion\":\"1.0\",\"scores\":" + STANDARD_SCORES + "}";

    assertThat(prompts.parseScoresWithServerHash(reply, PROFILE_HASH)).containsEntry(Dimension.CLARITY, 70);
  }

  @Test
  void standardResponseStillRequiresSchemaVersionAndEveryDimension() {
    String wrongSchema = "{\"schemaVersion\":\"2.0\",\"scores\":" + STANDARD_SCORES + "}";
    String missingDimension = "{\"schemaVersion\":\"1.0\",\"scores\":"
        + "[{\"unitId\":\"autonomy\",\"score\":80}]}";

    assertThatThrownBy(() -> prompts.parseScoresWithServerHash(wrongSchema, PROFILE_HASH))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> prompts.parseScoresWithServerHash(missingDimension, PROFILE_HASH))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void modularResponseWithAWrongOrMissingHashIsAccepted() {
    String truncated = "{\"schemaVersion\":\"1.0\",\"profileHash\":\"abc\",\"scores\":"
        + MODULAR_SCORES + "}";
    String withoutHash = "```json\n{\"schemaVersion\":\"1.0\",\"scores\":" + MODULAR_SCORES
        + "}\n```";

    assertThat(prompts.parseScoresModularWithServerHash(truncated, MODULAR_KEYS, PROFILE_HASH))
        .containsEntry("dim1", 75).containsEntry("dim2", 100);
    assertThat(prompts.parseScoresModularWithServerHash(withoutHash, MODULAR_KEYS, PROFILE_HASH))
        .containsEntry("dim1", 75);
  }

  @Test
  void modularResponseStillRejectsOutOfRangeAndMissingScores() {
    String outOfRange = "{\"schemaVersion\":\"1.0\",\"scores\":"
        + "[{\"unitId\":\"dim1\",\"score\":101},{\"unitId\":\"dim2\",\"score\":50}]}";
    String missing = "{\"schemaVersion\":\"1.0\",\"scores\":[{\"unitId\":\"dim1\",\"score\":75}]}";

    assertThatThrownBy(() -> prompts.parseScoresModularWithServerHash(outOfRange, MODULAR_KEYS, PROFILE_HASH))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> prompts.parseScoresModularWithServerHash(missing, MODULAR_KEYS, PROFILE_HASH))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void theStrictParserStillRejectsAMismatchedHash() {
    // La calibración institucional sigue validando el hash que devuelve el modelo.
    String reply = "{\"schemaVersion\":\"1.0\",\"profileHash\":\"" + "b".repeat(64)
        + "\",\"scores\":" + STANDARD_SCORES + "}";

    assertThatThrownBy(() -> prompts.parseScores(reply, PROFILE_HASH))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> prompts.parseScoresModular(
            "{\"schemaVersion\":\"1.0\",\"scores\":" + MODULAR_SCORES + "}", MODULAR_KEYS,
            PROFILE_HASH))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void promptsNoLongerAskTheModelToEchoTheHash() {
    var mapper = new ObjectMapper();
    CalibrationCase item = new CalibrationCase(UUID.randomUUID(),
        mapper.createObjectNode(), mapper.createObjectNode(), Map.of(), Map.of());

    assertThat(prompts.prompt("rubric", item)).doesNotContain("profileHash");
    assertThat(prompts.promptModular("rubric", item, List.of(), "instrucciones"))
        .doesNotContain("profileHash").contains("INSTRUCCIONES DOCENTE");
  }
}
