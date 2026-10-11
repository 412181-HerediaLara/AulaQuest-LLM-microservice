package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluableTranscript.Verdict;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.NullNode;
import org.junit.jupiter.api.Test;

/** Qué parte del chat se puede evaluar: vacío, solo fallas del servicio o mezcla. */
class EvaluableTranscriptTest {
  private final ObjectMapper mapper = new ObjectMapper();

  @Test
  void aMissingOrNullTranscriptHasNoChat() {
    assertThat(EvaluableTranscript.select(null).verdict()).isEqualTo(Verdict.NO_CHAT);
    assertThat(EvaluableTranscript.select(NullNode.getInstance()).verdict())
        .isEqualTo(Verdict.NO_CHAT);
  }

  @Test
  void anEmptyTranscriptHasNoChatAndIsNotEvaluable() {
    var selection = EvaluableTranscript.select(mapper.createArrayNode());

    assertThat(selection.verdict()).isEqualTo(Verdict.NO_CHAT);
    assertThat(selection.evaluable()).isFalse();
    assertThat(selection.reason()).isEqualTo("NO_CHAT");
  }

  @Test
  void aTranscriptWithOnlyUnavailableQuestionsHasNoUsableTutorResponse() {
    var transcript = turns(turn("student", "uno", "unavailable"), turn("student", "dos", "UNAVAILABLE"));

    var selection = EvaluableTranscript.select(transcript);

    assertThat(selection.verdict()).isEqualTo(Verdict.NO_USABLE_TUTOR_RESPONSE);
    assertThat(selection.evaluable()).isFalse();
    assertThat(selection.reason()).isEqualTo("NO_USABLE_TUTOR_RESPONSE");
    assertThat(selection.usable()).isEmpty();
  }

  @Test
  void aMixedTranscriptKeepsTheUsableTurnsAndDropsTheUnavailableOnes() {
    var transcript =
        turns(
            turn("student", "primera", "completed"),
            turn("tutor", "respuesta", "completed"),
            turn("student", "reintento", "unavailable"),
            turn("student", "bloqueada", "blocked"));

    var selection = EvaluableTranscript.select(transcript);

    assertThat(selection.evaluable()).isTrue();
    assertThat(selection.usable()).hasSize(3);
    assertThat(selection.usable().toString())
        .contains("primera", "respuesta", "bloqueada")
        .doesNotContain("reintento");
  }

  @Test
  void aTranscriptWithoutOutcomeFieldsIsEvaluatedAsItArrived() {
    var transcript = turns(turn("student", "hola", null), turn("tutor", "qué probaste", null));

    var selection = EvaluableTranscript.select(transcript);

    assertThat(selection.evaluable()).isTrue();
    assertThat(selection.usable()).isSameAs(transcript);
  }

  @Test
  void aTranscriptThatIsNotAnArrayIsLeftToTheEvaluatorAsItArrived() {
    JsonNode object = mapper.createObjectNode().put("role", "student");

    var selection = EvaluableTranscript.select(object);

    assertThat(selection.evaluable()).isTrue();
    assertThat(selection.usable()).isSameAs(object);
  }

  private ArrayNode turns(JsonNode... turns) {
    ArrayNode array = mapper.createArrayNode();
    for (JsonNode turn : turns) {
      array.add(turn);
    }
    return array;
  }

  private JsonNode turn(String role, String content, String outcome) {
    var turn = mapper.createObjectNode().put("role", role).put("content", content);
    if (outcome != null) {
      turn.put("outcome", outcome);
    }
    return turn;
  }
}
