package ar.edu.utn.frc.tup.piv.llm.application.service.generator;

import ar.edu.utn.frc.tup.piv.llm.domain.generator.GeneratedQuestion;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ChoiceConfig;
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
import java.util.Collections;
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
            "{\"type\":\"SHORT_ANSWER\",\"statement\":\"" + STATEMENT + "\",\"correctAnswer\":\" hash \"}",
            slot(QuestionType.SHORT_ANSWER),
            source);
    var essay =
        reader.read(
            "{\"type\":\"OPEN_ANSWER\",\"statement\":\"" + STATEMENT + "\",\"expectedAnswer\":\"Debe explicar el hash.\"}",
            slot(QuestionType.OPEN_ANSWER),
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
    assertThat(errorsOf("no es json", QuestionType.OPEN_ANSWER)).containsExactly("la respuesta no es JSON válido");
    assertThat(errorsOf("[1,2]", QuestionType.OPEN_ANSWER)).containsExactly("la respuesta debe ser un objeto JSON");
    assertThat(errorsOf("", QuestionType.OPEN_ANSWER)).containsExactly("la respuesta debe ser un objeto JSON");
    assertThat(errorsOf(null, QuestionType.OPEN_ANSWER)).containsExactly("la respuesta debe ser un objeto JSON");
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

  private static final String FIVE_OPTIONS =
      """
      {"type":"MULTIPLE_CHOICE","statement":"¿Cuáles son estructuras lineales?",
       "options":["Pila","Cola","Lista","Árbol","Grafo"],"correctOptionIndexes":[1,0]}""";

  private GeneratedQuestion readShaped(String json, int options, int correct) {
    return reader.read(
        json,
        new PlanSlot(
            QuestionType.MULTIPLE_CHOICE, Difficulty.EASY, new ChoiceConfig(options, correct)),
        GeneratorFixtures.fragment(java.util.UUID.randomUUID(), "doc.pdf", 1, 0));
  }

  @Test
  void aRequestedShapeReadsItsOptionsAndSeveralCorrectOnes() {
    var answer = (QuestionAnswer.Choice) readShaped(FIVE_OPTIONS, 5, 2).answer();

    assertThat(answer.options()).hasSize(5);
    assertThat(answer.correctIndexes()).containsExactly(0, 1);
  }

  @Test
  void aRequestedShapeAcceptsTheSingleIndexWithOneCorrect() {
    String json = FIVE_OPTIONS.replace("\"correctOptionIndexes\":[1,0]", "\"correctOptionIndex\":2");

    var answer = (QuestionAnswer.Choice) readShaped(json, 5, 1).answer();

    assertThat(answer.correctIndex()).isEqualTo(2);
  }

  @Test
  void aRequestedShapeRejectsOtherAmountsRepeatsAndMissingOptions() {
    org.assertj.core.api.Assertions.assertThatThrownBy(() -> readShaped(FIVE_OPTIONS, 4, 2))
        .isInstanceOf(InvalidQuestionException.class);
    java.util.List.of(
            FIVE_OPTIONS.replace("[1,0]", "[1]"),
            FIVE_OPTIONS.replace("[1,0]", "[1,1]"),
            FIVE_OPTIONS.replace("[1,0]", "[1,9]"),
            FIVE_OPTIONS.replace("[1,0]", "[1,\"a\"]"))
        .forEach(
            json ->
                org.assertj.core.api.Assertions.assertThatThrownBy(() -> readShaped(json, 5, 2))
                    .isInstanceOf(InvalidQuestionException.class));
  }

  @Test
  void withoutARequestedShapeSeveralCorrectOnesAreStillRejected() {
    assertThat(errorsOf(GOOD_CHOICE.replace("\"correctOptionIndex\":", "\"correctOptionIndexes\":"), QuestionType.MULTIPLE_CHOICE))
        .anyMatch(e -> e.contains("correctOptionIndex"));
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
    var prefix = "{\"type\":\"SHORT_ANSWER\",\"statement\":\"" + STATEMENT + "\",\"correctAnswer\":";

    assertThat(errorsOf(prefix + "\"dos palabras\"}", QuestionType.SHORT_ANSWER))
        .containsExactly("correctAnswer debe ser una sola palabra");
    assertThat(errorsOf(prefix + "\"\"}", QuestionType.SHORT_ANSWER))
        .containsExactly("correctAnswer debe tener entre 1 y 40 caracteres");
    assertThat(errorsOf(prefix + "\"" + "p".repeat(41) + "\"}", QuestionType.SHORT_ANSWER))
        .containsExactly("correctAnswer debe tener entre 1 y 40 caracteres");
    assertThat(errorsOf(prefix + "true}", QuestionType.SHORT_ANSWER)).hasSize(1);
  }

  @Test
  void essayNeedsAGuideAnswerWithinTheConfiguredLength() {
    var prefix = "{\"type\":\"OPEN_ANSWER\",\"statement\":\"" + STATEMENT + "\",\"expectedAnswer\":";

    assertThat(errorsOf(prefix + "\"corta\"}", QuestionType.OPEN_ANSWER))
        .containsExactly("expectedAnswer debe tener entre 20 y 1000 caracteres");
    assertThat(errorsOf(prefix + "\"" + "r".repeat(1001) + "\"}", QuestionType.OPEN_ANSWER)).hasSize(1);
    assertThat(errorsOf("{\"type\":\"OPEN_ANSWER\",\"statement\":\"" + STATEMENT + "\"}", QuestionType.OPEN_ANSWER)).hasSize(1);
  }

  @Test
  void reportsAllTheErrorsTogetherSoTheyCanGuideARegeneration() {
    var json = "{\"type\":\"OPEN_ANSWER\",\"statement\":\"corto\",\"expectedAnswer\":\"breve\"}";

    assertThat(errorsOf(json, QuestionType.OPEN_ANSWER)).hasSize(2);
    assertThatThrownBy(() -> reader.read(json, slot(QuestionType.OPEN_ANSWER), source))
        .isInstanceOf(InvalidQuestionException.class)
        .hasMessageContaining("statement")
        .hasMessageContaining("expectedAnswer");
  }

  private static String matching(String pairs) {
    return "{\"type\":\"MATCHING\",\"statement\":\"" + STATEMENT + "\",\"pairs\":[" + pairs + "]}";
  }

  private static String ordering(String items) {
    return "{\"type\":\"ORDERING\",\"statement\":\"" + STATEMENT + "\",\"orderedItems\":[" + items + "]}";
  }

  private static String missingWord(String text, String gaps) {
    return "{\"type\":\"MISSING_WORD\",\"statement\":\"" + STATEMENT + "\",\"text\":\"" + text
        + "\",\"gaps\":[" + gaps + "]}";
  }

  @Test
  void severalCorrectOptionsAreRejectedWithoutARequestedShape() {
    assertThat(
            errorsOf(
                GOOD_CHOICE.replace(
                    "\"correctOptionIndex\":1",
                    "\"correctOptionIndex\":1,\"correctOptionIndexes\":[1,2]"),
                QuestionType.MULTIPLE_CHOICE))
        .contains("correctOptionIndexes solo se acepta si el pedido definió la forma de la pregunta");
  }

  @Test
  void aFractionalCorrectOptionIndexIsRejected() {
    assertThat(
            errorsOf(
                GOOD_CHOICE.replace("\"correctOptionIndex\":1", "\"correctOptionIndex\":1.5"),
                QuestionType.MULTIPLE_CHOICE))
        .contains("correctOptionIndex debe indicar una sola opción existente");
  }

  @Test
  void theStructuredTypesKeepTheLengthAndCountLimitsSharedWithTheFront() {
    String longItem = "x".repeat(201);
    assertThat(
            errorsOf(
                matching("{\"left\":\"Pila\",\"right\":\"LIFO\"},{\"left\":\"Cola\",\"right\":\"lifo\"}"),
                QuestionType.MATCHING))
        .containsExactly("los elementos de cada lado de pairs deben ser distintos entre sí");
    assertThat(
            errorsOf(
                matching("{\"left\":\"" + longItem + "\",\"right\":\"LIFO\"},{\"left\":\"Cola\",\"right\":\"FIFO\"}"),
                QuestionType.MATCHING))
        .containsExactly("cada left debe tener entre 1 y 200 caracteres");
    String nine =
        String.join(
            ",", java.util.stream.IntStream.rangeClosed(1, 9).mapToObj(i -> "\"Paso " + i + "\"").toList());
    assertThat(errorsOf(ordering(nine), QuestionType.ORDERING))
        .containsExactly("orderedItems debe tener entre 3 y 8 elementos");
    assertThat(errorsOf(ordering("\"Uno\",\"Dos\",\"" + longItem + "\""), QuestionType.ORDERING))
        .containsExactly("cada elemento de orderedItems debe tener entre 1 y 200 caracteres");
    String text = "Una pila apila y ___ elementos en orden.";
    assertThat(
            errorsOf(
                missingWord(text, "{\"options\":[\"a\",\"b\",\"c\",\"d\",\"e\"],\"correctIndex\":0}"),
                QuestionType.MISSING_WORD))
        .containsExactly("cada hueco debe tener entre 2 y 4 opciones");
    assertThat(
            errorsOf(
                missingWord(text, "{\"options\":[\"a\",\"" + longItem + "\"],\"correctIndex\":0}"),
                QuestionType.MISSING_WORD))
        .containsExactly("cada opción de un hueco debe tener entre 1 y 200 caracteres");
    assertThat(
            errorsOf(
                missingWord("___ " + "x".repeat(497), "{\"options\":[\"a\",\"b\"],\"correctIndex\":0}"),
                QuestionType.MISSING_WORD))
        .containsExactly("text debe tener entre 10 y 500 caracteres");
  }

  @Test
  void readsAMatchingQuestionWithItsPairsInOrder() {
    var question =
        reader.read(
            matching("{\"left\":\"Pila\",\"right\":\"LIFO\"},{\"left\":\" Cola \",\"right\":\"FIFO\"}"),
            slot(QuestionType.MATCHING),
            source);

    assertThat(question.answer())
        .isEqualTo(
            new QuestionAnswer.Matching(
                List.of(new QuestionAnswer.Pair("Pila", "LIFO"), new QuestionAnswer.Pair("Cola", "FIFO"))));
    assertThat(question.type()).isEqualTo(QuestionType.MATCHING);
  }

  @Test
  void matchingNeedsEnoughDistinctNonBlankPairs() {
    assertThat(errorsOf(matching("{\"left\":\"Pila\",\"right\":\"LIFO\"}"), QuestionType.MATCHING))
        .anyMatch(error -> error.startsWith("pairs debe tener entre"));
    assertThat(
            errorsOf(
                matching("{\"left\":\"Pila\",\"right\":\"LIFO\"},{\"left\":\"pila\",\"right\":\"FIFO\"}"),
                QuestionType.MATCHING))
        .contains("los elementos de cada lado de pairs deben ser distintos entre sí");
    assertThat(
            errorsOf(
                matching("{\"left\":\"Pila\",\"right\":\"\"},{\"left\":\"Cola\",\"right\":\"FIFO\"}"),
                QuestionType.MATCHING))
        .anyMatch(error -> error.startsWith("cada right"));
    String nine =
        String.join(
            ",",
            java.util.stream.IntStream.rangeClosed(1, 9)
                .mapToObj(i -> "{\"left\":\"L" + i + "\",\"right\":\"R" + i + "\"}")
                .toList());
    assertThat(errorsOf(matching(nine), QuestionType.MATCHING))
        .anyMatch(error -> error.startsWith("pairs debe tener entre"));
  }

  @Test
  void readsAnOrderingQuestionWithItsItemsInTheCorrectOrder() {
    var question =
        reader.read(
            ordering("\"Calcular\",\"Ubicar\",\"Agregar\""), slot(QuestionType.ORDERING), source);

    assertThat(question.answer())
        .isEqualTo(new QuestionAnswer.Ordering(List.of("Calcular", "Ubicar", "Agregar")));
  }

  @Test
  void orderingNeedsAtLeastThreeDistinctItems() {
    assertThat(errorsOf(ordering("\"Uno\",\"Dos\""), QuestionType.ORDERING))
        .anyMatch(error -> error.startsWith("orderedItems debe tener entre"));
    assertThat(errorsOf(ordering("\"Uno\",\"Dos\",\"uno\""), QuestionType.ORDERING))
        .contains("los elementos de orderedItems deben ser distintos entre sí");
    assertThat(errorsOf(ordering("\"Uno\",2,\"Tres\""), QuestionType.ORDERING))
        .anyMatch(error -> error.startsWith("cada elemento de orderedItems"));
  }

  @Test
  void readsAMissingWordQuestionWithOneMarkerPerGap() {
    var question =
        reader.read(
            missingWord(
                "Una pila apila y ___ elementos; una cola ___ por el final.",
                "{\"options\":[\"desapila\",\"encola\"],\"correctIndex\":0},"
                    + "{\"options\":[\"encola\",\"desapila\",\"ordena\"],\"correctIndex\":0}"),
            slot(QuestionType.MISSING_WORD),
            source);

    assertThat(question.answer())
        .isEqualTo(
            new QuestionAnswer.MissingWord(
                "Una pila apila y ___ elementos; una cola ___ por el final.",
                List.of(
                    new QuestionAnswer.Gap(List.of("desapila", "encola"), 0),
                    new QuestionAnswer.Gap(List.of("encola", "desapila", "ordena"), 0))));
  }

  @Test
  void missingWordNeedsAsManyMarkersAsGaps() {
    assertThat(
            errorsOf(
                missingWord(
                    "Una pila apila y ___ elementos sin otro hueco.",
                    "{\"options\":[\"a\",\"b\"],\"correctIndex\":0},{\"options\":[\"c\",\"d\"],\"correctIndex\":1}"),
                QuestionType.MISSING_WORD))
        .contains("text debe tener un ___ por cada hueco de gaps");
    assertThat(errorsOf(missingWord("Un texto largo sin huecos para completar.", ""), QuestionType.MISSING_WORD))
        .contains("gaps debe tener entre 1 y " + StructuredAnswerReader.MAX_GAPS + " huecos");
    int tooMany = StructuredAnswerReader.MAX_GAPS + 1;
    String manyMarkers = "Texto con huecos: " + "___ ".repeat(tooMany).trim();
    String manyGaps =
        String.join(",", Collections.nCopies(tooMany, "{\"options\":[\"a\",\"b\"],\"correctIndex\":0}"));
    assertThat(errorsOf(missingWord(manyMarkers, manyGaps), QuestionType.MISSING_WORD))
        .containsExactly("gaps debe tener entre 1 y " + StructuredAnswerReader.MAX_GAPS + " huecos");
  }

  @Test
  void eachGapNeedsDistinctOptionsAndAnExistingCorrectIndex() {
    String text = "Una pila apila y ___ elementos en orden.";
    assertThat(
            errorsOf(missingWord(text, "{\"options\":[\"solo\"],\"correctIndex\":0}"), QuestionType.MISSING_WORD))
        .anyMatch(error -> error.startsWith("cada hueco debe tener entre"));
    assertThat(
            errorsOf(
                missingWord(text, "{\"options\":[\"Igual\",\"igual\"],\"correctIndex\":0}"),
                QuestionType.MISSING_WORD))
        .contains("las opciones de cada hueco deben ser distintas entre sí");
    assertThat(
            errorsOf(
                missingWord(text, "{\"options\":[\"a\",\"b\"],\"correctIndex\":2}"), QuestionType.MISSING_WORD))
        .contains("correctIndex de cada hueco debe indicar una opción existente");
    assertThat(
            errorsOf(
                missingWord(text, "{\"options\":[\"a\",\"b\"],\"correctIndex\":\"0\"}"), QuestionType.MISSING_WORD))
        .contains("correctIndex de cada hueco debe indicar una opción existente");
  }
}
