package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import org.junit.jupiter.api.Test;

/** Recorte de la transcripción del evaluador: el alumno nunca se toca. */
class EvaluatorTranscriptBudgetTest {
  private final ObjectMapper mapper = new ObjectMapper();

  private ArrayNode turns(String studentText, String... tutorTexts) {
    ArrayNode all = mapper.createArrayNode();
    all.add(mapper.createObjectNode().put("role", "student").put("content", studentText));
    for (String tutor : tutorTexts) {
      all.add(mapper.createObjectNode().put("role", "tutor").put("content", tutor));
    }
    return all;
  }

  @Test
  void underTheLimitNothingChanges() {
    var original = turns("hola", "chau");

    var result = EvaluatorTranscriptBudget.apply(original, 1_000);

    assertThat(result.truncated()).isFalse();
    assertThat(result.removedChars()).isZero();
    assertThat(result.transcript()).isEqualTo(original);
  }

  @Test
  void nullAndNonArrayPassThrough() {
    assertThat(EvaluatorTranscriptBudget.apply(null, 10).truncated()).isFalse();
    JsonNode text = mapper.getNodeFactory().textNode("x".repeat(100));
    assertThat(EvaluatorTranscriptBudget.apply(text, 10).transcript()).isSameAs(text);
  }

  @Test
  void overTheLimitTrimsTheLongestTutorTurnsAndKeepsTheStudentIntact() {
    String student = "alumno ".repeat(100);
    String longTutor = "T".repeat(5_000);
    String shortTutor = "corto";
    var original = turns(student, longTutor, shortTutor);

    var result = EvaluatorTranscriptBudget.apply(original, 3_000);

    assertThat(result.truncated()).isTrue();
    assertThat(result.removedChars()).isPositive();
    assertThat(result.transcript().get(0).path("content").asText()).isEqualTo(student);
    assertThat(result.transcript().get(2).path("content").asText()).isEqualTo(shortTutor);
    String trimmed = result.transcript().get(1).path("content").asText();
    assertThat(trimmed).contains("[…recortado " + result.removedChars() + " caracteres…]");
    assertThat(trimmed).startsWith("TTT").endsWith("TTT");
    assertThat(result.transcript().toString().length()).isLessThanOrEqualTo(3_000);
    assertThat(original.get(1).path("content").asText()).isEqualTo(longTutor);
  }

  @Test
  void otherTurnFieldsSurviveTheTrim() {
    var original = turns("hola", "T".repeat(5_000));
    ((com.fasterxml.jackson.databind.node.ObjectNode) original.get(1))
        .putArray("returned_blocks").add("bloque");

    var result = EvaluatorTranscriptBudget.apply(original, 1_000);

    assertThat(result.transcript().get(1).path("returned_blocks").get(0).asText()).isEqualTo("bloque");
  }

  @Test
  void studentTurnsAloneStayEvenIfTheyExceedTheLimit() {
    var original = turns("a".repeat(5_000));

    var result = EvaluatorTranscriptBudget.apply(original, 1_000);

    assertThat(result.truncated()).isFalse();
    assertThat(result.transcript()).isEqualTo(original);
  }

  @Test
  void unknownRolesAreNeverTrimmed() {
    var original = mapper.createArrayNode()
        .add(mapper.createObjectNode().put("role", "weird").put("content", "x".repeat(5_000)));

    assertThat(EvaluatorTranscriptBudget.apply(original, 1_000).truncated()).isFalse();
  }

  @Test
  void whenTheTutorAloneCannotCoverTheExcessEachTurnKeepsTheMinimum() {
    var original = turns("a".repeat(3_000), "T".repeat(1_000));

    var result = EvaluatorTranscriptBudget.apply(original, 500);

    assertThat(result.truncated()).isTrue();
    assertThat(result.transcript().get(0).path("content").asText()).hasSize(3_000);
  }

  @Test
  void aNonPositiveLimitIsRejected() {
    assertThatThrownBy(() -> EvaluatorTranscriptBudget.apply(turns("a"), 0))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
