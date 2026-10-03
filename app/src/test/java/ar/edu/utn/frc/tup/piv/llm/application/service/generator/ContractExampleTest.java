package ar.edu.utn.frc.tup.piv.llm.application.service.generator;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.generator.AnswerGrounding;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.Difficulty;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GeneratedQuestion;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GeneratorLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.PlanSlot;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionType;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.SourceFragment;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * El contrato de ejemplo para Tema 04 (docs/01-vision-alcance-y-entrega/03-entregas/
 * ejemplo-contrato-preguntas-teoricas-tema-04.md) no puede quedar desactualizado respecto del
 * código: cada pregunta del ejemplo tiene que pasar la validación real del generador y el ejemplo
 * tiene que cubrir todos los tipos.
 */
class ContractExampleTest {

  private static final String EXAMPLE = "/contract-example/theory-question-set.example.json";
  private static final ObjectMapper JSON = new ObjectMapper();
  private final QuestionJsonReader reader = new QuestionJsonReader(JSON, GeneratorLimits.defaults());

  private static JsonNode example() throws IOException {
    try (InputStream stream = ContractExampleTest.class.getResourceAsStream(EXAMPLE)) {
      return JSON.readTree(stream);
    }
  }

  private static List<JsonNode> questions(JsonNode root) {
    List<JsonNode> questions = new ArrayList<>();
    root.path("questions").forEach(questions::add);
    return questions;
  }

  private static SourceFragment sourceOf(JsonNode question) {
    JsonNode source = question.path("source");
    return new SourceFragment(
        UUID.randomUUID(),
        UUID.fromString(source.path("documentId").asText()),
        source.path("documentName").asText(),
        source.path("pageNumber").asInt(),
        source.path("chunkIndex").asInt(),
        source.path("text").asText());
  }

  @Test
  void theExampleCarriesTheVersionAndTheEnvelopeFields() throws IOException {
    JsonNode root = example();

    assertThat(root.path("contractVersion").asText()).endsWith("EJEMPLO");
    assertThat(UUID.fromString(root.path("evaluationId").asText())).isNotNull();
    assertThat(UUID.fromString(root.path("courseCohortId").asText())).isNotNull();
    assertThat(root.path("generation").path("promptVersion").asText())
        .isEqualTo(QuestionPrompt.VERSION);
  }

  @Test
  void theExampleCoversEveryQuestionType() throws IOException {
    List<String> typesInExample =
        questions(example()).stream().map(question -> question.path("type").asText()).toList();

    assertThat(typesInExample)
        .containsExactlyInAnyOrderElementsOf(
            Arrays.stream(QuestionType.values()).map(Enum::name).toList());
  }

  @Test
  void everyExampleQuestionPassesTheRealValidationAndIsGroundedInItsSource() throws IOException {
    for (JsonNode question : questions(example())) {
      QuestionType type = QuestionType.valueOf(question.path("type").asText());
      Difficulty difficulty = Difficulty.valueOf(question.path("difficulty").asText());

      GeneratedQuestion read =
          reader.read(question.toString(), new PlanSlot(type, difficulty), sourceOf(question));

      assertThat(read.type()).isEqualTo(type);
      assertThat(read.difficulty()).isEqualTo(difficulty);
      assertThat(read.source().text()).isNotBlank();
      assertThat(AnswerGrounding.errorsOf(read)).isEmpty();
    }
  }
}
