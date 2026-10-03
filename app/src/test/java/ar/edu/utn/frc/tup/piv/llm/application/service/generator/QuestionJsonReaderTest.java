package ar.edu.utn.frc.tup.piv.llm.application.service.generator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.generator.Difficulty;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GeneratorFixtures;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GeneratorLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.InvalidQuestionException;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.PlanSlot;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionAnswer;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionType;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.SourceFragment;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class QuestionJsonReaderTest {

  private static final String STATEMENT = "¿Qué estructura acelera la búsqueda por clave?";
  private static final String GOOD_CHOICE =
      """
      {"type":"MULTIPLE_CHOICE","statement":"%s","options":["Lista","Índice hash","Pila","Cola"],"correctOptionIndex":1}
      """
          .formatted(STATEMENT);

  private final QuestionJsonReader reader =
      new QuestionJsonReader(new ObjectMapper(), GeneratorLimits.defaults());
  private final SourceFragment source = GeneratorFixtures.fragment(UUID.randomUUID(), "a.pdf", 4, 2);

  private static PlanSlot slot(QuestionType type) {
    return new PlanSlot(type, Difficulty.HARD);
  }

  private List<String> errorsOf(String json, QuestionType type) {
    var thrown =
        org.junit.jupiter.api.Assertions.assertThrows(
            InvalidQuestionException.class, () -> reader.read(json, slot(type), source));
    return thrown.errors();
  }

  @Test
  void readsAMultipleChoiceQuestionAndKeepsTheSlotDifficultyAndTheSource() {
    var question = reader.read(GOOD_CHOICE, slot(QuestionType.MULTIPLE_CHOICE), source);

    assertThat(question.statement()).isEqualTo(STATEMENT);
    assertThat(question.difficulty()).isEqualTo(Difficulty.HARD);
    assertThat(question.source()).isEqualTo(source);
    assertThat(question.answer())
        .isEqualTo(new QuestionAnswer.Choice(List.of("Lista", "Índice hash", "Pila", "Cola"), 1));
  }

  @Test
  void readsTrueFalseSingleWordAndEssayQuestions() {
    var trueFalse =
        reader.read(
            "{\"type\":\"TRUE_FALSE\",\"statement\":\"" + STATEMENT + "\",\"correctAnswer\":false}",
            slot(QuestionType.TRUE_FALSE),
            source);
    var word =
        reader.read(
            "{\"type\":\"SINGLE_WORD\",\"statement\":\"" + STATEMENT + "\",\"correctAnswer\":\" hash \"}",
            slot(QuestionType.SINGLE_WORD),
            source);
    var essay =
        reader.read(
            "{\"type\":\"ESSAY\",\"statement\":\"" + STATEMENT + "\",\"expectedAnswer\":\"Debe explicar el hash.\"}",
            slot(QuestionType.ESSAY),
            source);

    assertThat(trueFalse.answer()).isEqualTo(new QuestionAnswer.TrueFalse(false));
    assertThat(word.answer()).isEqualTo(new QuestionAnswer.SingleWord("hash"));
    assertThat(essay.answer()).isEqualTo(new QuestionAnswer.Essay("Debe explicar el hash."));
  }

  @Test
  void toleratesACodeFenceAndUnknownFields() {
    var fenced = "```json\n" + GOOD_CHOICE.trim().replace("}", ",\"extra\":1}") + "\n```";

    var question = reader.read(fenced, slot(QuestionType.MULTIPLE_CHOICE), source);

    assertThat(question.type()).isEqualTo(QuestionType.MULTIPLE_CHOICE);
  }

  @Test
  void toleratesConversationalTextAroundJson() {
    var conversational = "Aquí está la pregunta generada:\n" + GOOD_CHOICE + "\nEspero que sea de utilidad.";

    var question = reader.read(conversational, slot(QuestionType.MULTIPLE_CHOICE), source);

    assertThat(question.type()).isEqualTo(QuestionType.MULTIPLE_CHOICE);
  }

  @Test
  void rejectsAnythingThatIsNotAJsonObject() {
    assertThat(errorsOf("no es json", QuestionType.ESSAY)).containsExactly("la respuesta no es JSON válido");
    assertThat(errorsOf("[1,2]", QuestionType.ESSAY)).containsExactly("la respuesta debe ser un objeto JSON");
    assertThat(errorsOf("", QuestionType.ESSAY)).containsExactly("la respuesta debe ser un objeto JSON");
    assertThat(errorsOf(null, QuestionType.ESSAY)).containsExactly("la respuesta debe ser un objeto JSON");
  }

  @Test
  void rejectsATypeDifferentFromTheOneOfTheSlot() {
    assertThat(errorsOf(GOOD_CHOICE, QuestionType.TRUE_FALSE)).anyMatch(e -> e.contains("type debe ser TRUE_FALSE"));
  }

  @Test
  void checksTheStatementLength() {
    var tooShort = GOOD_CHOICE.replace(STATEMENT, "¿Qué?");
    var tooLong = GOOD_CHOICE.replace(STATEMENT, "x".repeat(501));

    assertThat(errorsOf(tooShort, QuestionType.MULTIPLE_CHOICE)).anyMatch(e -> e.startsWith("statement"));
    assertThat(errorsOf(tooLong, QuestionType.MULTIPLE_CHOICE)).anyMatch(e -> e.startsWith("statement"));
  }

  @Test
  void multipleChoiceNeedsExactlyTheConfiguredDistinctOptionsAndOneExistingCorrectIndex() {
    assertThat(errorsOf(GOOD_CHOICE.replace(",\"Cola\"", ""), QuestionType.MULTIPLE_CHOICE))
        .anyMatch(e -> e.contains("exactamente 4"));
    assertThat(errorsOf(GOOD_CHOICE.replace("\"Pila\"", "\"lista\""), QuestionType.MULTIPLE_CHOICE))
        .anyMatch(e -> e.contains("distintas"));
    assertThat(errorsOf(GOOD_CHOICE.replace("\"Pila\"", "\"\""), QuestionType.MULTIPLE_CHOICE))
        .anyMatch(e -> e.startsWith("cada opción"));
    assertThat(errorsOf(GOOD_CHOICE.replace("\"Pila\"", "7"), QuestionType.MULTIPLE_CHOICE))
        .anyMatch(e -> e.startsWith("cada opción"));
    assertThat(errorsOf(GOOD_CHOICE.replace("\"correctOptionIndex\":1", "\"correctOptionIndex\":4"), QuestionType.MULTIPLE_CHOICE))
        .anyMatch(e -> e.contains("correctOptionIndex"));
    assertThat(errorsOf(GOOD_CHOICE.replace("\"correctOptionIndex\":1", "\"correctOptionIndex\":-1"), QuestionType.MULTIPLE_CHOICE))
        .anyMatch(e -> e.contains("correctOptionIndex"));
    assertThat(errorsOf(GOOD_CHOICE.replace("\"correctOptionIndex\":1", "\"correctOptionIndex\":\"1\""), QuestionType.MULTIPLE_CHOICE))
        .anyMatch(e -> e.contains("correctOptionIndex"));
    assertThat(errorsOf(GOOD_CHOICE.replace("\"options\"", "\"opciones\""), QuestionType.MULTIPLE_CHOICE))
        .anyMatch(e -> e.contains("exactamente 4"));
    assertThat(errorsOf(GOOD_CHOICE.replace("\"Cola\"", "\"" + "c".repeat(201) + "\""), QuestionType.MULTIPLE_CHOICE))
        .anyMatch(e -> e.startsWith("cada opción"));
  }

  @Test
  void anIndexTooBigForAnIntDoesNotWrapAroundToAValidOne() {
    // 4294967296 = 2^32, que truncado a int daría 0.
    assertThat(
            errorsOf(
                GOOD_CHOICE.replace("\"correctOptionIndex\":1", "\"correctOptionIndex\":4294967296"),
                QuestionType.MULTIPLE_CHOICE))
        .anyMatch(e -> e.contains("correctOptionIndex"));
  }

  @Test
  void theNumberOfOptionsFollowsTheConfiguration() {
    var base = GeneratorLimits.defaults();
    var threeOptions =
        new GeneratorLimits(
            base.request(),
            new GeneratorLimits.QuestionLimits(
                base.question().statement(), base.question().essayAnswer(), 3, 200, 40));
    var strict = new QuestionJsonReader(new ObjectMapper(), threeOptions);
    var json =
        "{\"type\":\"MULTIPLE_CHOICE\",\"statement\":\"" + STATEMENT + "\",\"options\":[\"a\",\"b\",\"c\"],\"correctOptionIndex\":2}";

    assertThat(strict.read(json, slot(QuestionType.MULTIPLE_CHOICE), source).answer())
        .isEqualTo(new QuestionAnswer.Choice(List.of("a", "b", "c"), 2));
    assertThat(errorsOf(json, QuestionType.MULTIPLE_CHOICE)).anyMatch(e -> e.contains("exactamente 4"));
  }

  @Test
  void repeatedOptionsAreReportedOnlyOnce() {
    var json =
        "{\"type\":\"MULTIPLE_CHOICE\",\"statement\":\"" + STATEMENT
            + "\",\"options\":[\"a\",\"a\",\"a\",\"a\"],\"correctOptionIndex\":0}";

    assertThat(errorsOf(json, QuestionType.MULTIPLE_CHOICE))
        .filteredOn(e -> e.contains("distintas"))
        .hasSize(1);
  }

  @Test
  void trueFalseNeedsARealBoolean() {
    var asText = "{\"type\":\"TRUE_FALSE\",\"statement\":\"" + STATEMENT + "\",\"correctAnswer\":\"true\"}";
    var missing = "{\"type\":\"TRUE_FALSE\",\"statement\":\"" + STATEMENT + "\"}";

    assertThat(errorsOf(asText, QuestionType.TRUE_FALSE)).containsExactly("correctAnswer debe ser true o false");
    assertThat(errorsOf(missing, QuestionType.TRUE_FALSE)).containsExactly("correctAnswer debe ser true o false");
  }

  @Test
  void singleWordNeedsOneShortWord() {
    var prefix = "{\"type\":\"SINGLE_WORD\",\"statement\":\"" + STATEMENT + "\",\"correctAnswer\":";

    assertThat(errorsOf(prefix + "\"dos palabras\"}", QuestionType.SINGLE_WORD))
        .containsExactly("correctAnswer debe ser una sola palabra");
    assertThat(errorsOf(prefix + "\"\"}", QuestionType.SINGLE_WORD))
        .containsExactly("correctAnswer debe tener entre 1 y 40 caracteres");
    assertThat(errorsOf(prefix + "\"" + "p".repeat(41) + "\"}", QuestionType.SINGLE_WORD))
        .containsExactly("correctAnswer debe tener entre 1 y 40 caracteres");
    assertThat(errorsOf(prefix + "true}", QuestionType.SINGLE_WORD)).hasSize(1);
  }

  @Test
  void essayNeedsAGuideAnswerWithinTheConfiguredLength() {
    var prefix = "{\"type\":\"ESSAY\",\"statement\":\"" + STATEMENT + "\",\"expectedAnswer\":";

    assertThat(errorsOf(prefix + "\"corta\"}", QuestionType.ESSAY))
        .containsExactly("expectedAnswer debe tener entre 20 y 1000 caracteres");
    assertThat(errorsOf(prefix + "\"" + "r".repeat(1001) + "\"}", QuestionType.ESSAY)).hasSize(1);
    assertThat(errorsOf("{\"type\":\"ESSAY\",\"statement\":\"" + STATEMENT + "\"}", QuestionType.ESSAY)).hasSize(1);
  }

  @Test
  void reportsAllTheErrorsTogetherSoTheyCanGuideARegeneration() {
    var json = "{\"type\":\"ESSAY\",\"statement\":\"corto\",\"expectedAnswer\":\"breve\"}";

    assertThat(errorsOf(json, QuestionType.ESSAY)).hasSize(2);
    assertThatThrownBy(() -> reader.read(json, slot(QuestionType.ESSAY), source))
        .isInstanceOf(InvalidQuestionException.class)
        .hasMessageContaining("statement")
        .hasMessageContaining("expectedAnswer");
  }
}
