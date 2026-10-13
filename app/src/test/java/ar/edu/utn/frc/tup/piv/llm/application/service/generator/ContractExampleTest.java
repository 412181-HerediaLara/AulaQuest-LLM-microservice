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
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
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
        UUID.fromString(source.path("document_id").asText()),
        source.path("document_name").asText(),
        source.path("page_number").asInt(),
        source.path("chunk_index").asInt(),
        source.path("text").asText());
  }

  /**
   * El ejemplo viaja en snake_case (cable del contrato de Tema 04), pero {@link QuestionJsonReader}
   * sigue leyendo el JSON camelCase del modelo: se convierte la copia del cable a la forma interna
   * antes de validarla, sin relajar los nombres de cable del ejemplo.
   */
  private static JsonNode readerInput(JsonNode node) {
    if (node.isObject()) {
      ObjectNode mapped = JSON.createObjectNode();
      node.fields()
          .forEachRemaining(
              field -> mapped.set(camelCase(field.getKey()), readerInput(field.getValue())));
      return mapped;
    }
    if (node.isArray()) {
      ArrayNode mapped = JSON.createArrayNode();
      node.forEach(item -> mapped.add(readerInput(item)));
      return mapped;
    }
    return node;
  }

  private static String camelCase(String snake) {
    StringBuilder camel = new StringBuilder(snake.length());
    boolean uppercaseNext = false;
    for (int index = 0; index < snake.length(); index++) {
      char current = snake.charAt(index);
      if (current == '_') {
        uppercaseNext = true;
      } else if (uppercaseNext) {
        camel.append(Character.toUpperCase(current));
        uppercaseNext = false;
      } else {
        camel.append(current);
      }
    }
    return camel.toString();
  }

  @Test
  void theExampleCarriesTheVersionAndTheEnvelopeFields() throws IOException {
    JsonNode root = example();

    assertThat(root.path("contract_version").asText()).endsWith("EJEMPLO");
    assertThat(UUID.fromString(root.path("evaluation_id").asText())).isNotNull();
    assertThat(UUID.fromString(root.path("course_cohort_id").asText())).isNotNull();
    assertThat(root.path("generation").path("prompt_version").asText())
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
          reader.read(
              readerInput(question).toString(), new PlanSlot(type, difficulty), sourceOf(question));

      assertThat(read.type()).isEqualTo(type);
      assertThat(read.difficulty()).isEqualTo(difficulty);
      assertThat(read.source().text()).isNotBlank();
      assertThat(AnswerGrounding.errorsOf(read)).isEmpty();
    }
  }
}
