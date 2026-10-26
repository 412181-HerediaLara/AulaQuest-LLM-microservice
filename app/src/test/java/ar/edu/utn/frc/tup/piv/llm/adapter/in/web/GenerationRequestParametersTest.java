package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.service.generator.GenerationRequestService;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.Difficulty;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.DocumentRange;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationFixtures;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationKind;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationSpec;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.MaterialScope;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.PlanRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionType;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Los parámetros del estado: claves en minúscula y en el orden del enum, lo ausente no se envía y
 * lo que se devuelve se puede volver a mandar al alta.
 */
class GenerationRequestParametersTest {
  private static final Locale ORIGINAL_LOCALE = Locale.getDefault();
  private static final UUID DOCUMENT = UUID.fromString("11111111-1111-1111-1111-111111111111");

  private final ObjectMapper json = new ObjectMapper();

  @AfterEach
  void restoreLocale() {
    Locale.setDefault(ORIGINAL_LOCALE);
  }

  private static GenerationSpec spec(
      Map<QuestionType, Integer> types,
      Map<Difficulty, Integer> difficulties,
      List<DocumentRange> documents,
      String focusTopic,
      String instructions) {
    return new GenerationSpec(
        GenerationKind.THEORY,
        new PlanRequest(10, types, difficulties),
        new MaterialScope(documents, focusTopic),
        instructions,
        GenerationFixtures.SEED);
  }

  private static GenerationSpec bare(List<DocumentRange> documents) {
    return spec(Map.of(QuestionType.OPEN_ANSWER, 100), Map.of(Difficulty.EASY, 100), documents, null, null);
  }

  private JsonNode parametersOf(GenerationSpec spec) throws Exception {
    return json.readTree(json.writeValueAsString(GenerationRequestController.Parameters.of(spec)));
  }

  private static List<String> names(JsonNode object) {
    List<String> names = new ArrayList<>();
    object.fieldNames().forEachRemaining(names::add);
    return names;
  }

  @Test
  void everyQuestionTypeKeyIsLowercaseAndFollowsTheEnumOrder() throws Exception {
    // Se carga al revés y en un HashMap: el orden tiene que salir del enum, no de la carga.
    Map<QuestionType, Integer> reversed = new HashMap<>();
    QuestionType[] types = QuestionType.values();
    for (int i = types.length - 1; i >= 0; i--) {
      reversed.put(types[i], 25);
    }

    JsonNode parameters = parametersOf(spec(reversed, Map.of(Difficulty.EASY, 100), List.of(), null, null));

    List<String> expected = Arrays.stream(types).map(t -> t.name().toLowerCase(Locale.ROOT)).toList();
    assertThat(names(parameters.get("type_percent"))).containsExactlyElementsOf(expected);
    assertThat(expected)
        .containsExactly(
            "multiple_choice", "true_false", "short_answer", "open_answer", "matching", "ordering", "missing_word",
            "numeric", "cloze");
    expected.forEach(key -> assertThat(parameters.get("type_percent").get(key).asInt()).isEqualTo(25));
  }

  @Test
  void everyDifficultyKeyIsLowercaseAndFollowsTheEnumOrder() throws Exception {
    Map<Difficulty, Integer> reversed = new HashMap<>();
    Difficulty[] levels = Difficulty.values();
    for (int i = levels.length - 1; i >= 0; i--) {
      reversed.put(levels[i], 30 + i);
    }

    JsonNode parameters = parametersOf(spec(Map.of(QuestionType.OPEN_ANSWER, 100), reversed, List.of(), null, null));

    assertThat(names(parameters.get("difficulty_percent"))).containsExactly("easy", "medium", "hard");
    assertThat(parameters.get("difficulty_percent").get("easy").asInt()).isEqualTo(30);
    assertThat(parameters.get("difficulty_percent").get("hard").asInt()).isEqualTo(32);
  }

  @Test
  void theKeysDoNotDependOnTheDefaultLocale() throws Exception {
    // En turco la I mayúscula pasa a ı sin punto: "CHOICE" sería "choıce" sin Locale.ROOT.
    Locale.setDefault(Locale.forLanguageTag("tr-TR"));
    Map<QuestionType, Integer> all = new HashMap<>();
    Arrays.stream(QuestionType.values()).forEach(type -> all.put(type, 25));
    Map<Difficulty, Integer> levels = new HashMap<>();
    Arrays.stream(Difficulty.values()).forEach(level -> levels.put(level, 30));

    JsonNode parameters = parametersOf(spec(all, levels, List.of(), null, null));

    assertThat(names(parameters.get("type_percent")))
        .containsExactly(
            "multiple_choice", "true_false", "short_answer", "open_answer", "matching", "ordering", "missing_word",
            "numeric", "cloze");
    assertThat(names(parameters.get("difficulty_percent"))).containsExactly("easy", "medium", "hard");
  }

  @Test
  void emptyDocumentsAreSentAsAnEmptyList() throws Exception {
    JsonNode parameters = parametersOf(bare(List.of()));

    assertThat(parameters.has("documents")).isTrue();
    assertThat(parameters.get("documents").isArray()).isTrue();
    assertThat(parameters.get("documents")).isEmpty();
  }

  @Test
  void absentFocusTopicAndInstructionsAreOmitted() throws Exception {
    JsonNode parameters = parametersOf(bare(List.of(new DocumentRange(DOCUMENT, null, null))));

    assertThat(names(parameters))
        .containsExactlyInAnyOrder("type_percent", "difficulty_percent", "documents");
  }

  @Test
  void presentFocusTopicAndInstructionsAreSent() throws Exception {
    JsonNode parameters =
        parametersOf(
            spec(
                Map.of(QuestionType.OPEN_ANSWER, 100),
                Map.of(Difficulty.EASY, 100),
                List.of(new DocumentRange(DOCUMENT, null, null)),
                "listas",
                "Preguntas cortas"));

    assertThat(parameters.get("focus_topic").asText()).isEqualTo("listas");
    assertThat(parameters.get("instructions").asText()).isEqualTo("Preguntas cortas");
  }

  @Test
  void aDocumentWithoutRangeOmitsBothPages() throws Exception {
    JsonNode documents = parametersOf(bare(List.of(new DocumentRange(DOCUMENT, null, null)))).get("documents");

    assertThat(names(documents.get(0))).containsExactly("document_id");
    assertThat(documents.get(0).get("document_id").asText()).isEqualTo(DOCUMENT.toString());
  }

  @Test
  void aPartialRangeKeepsOnlyThePageThatWasAsked() throws Exception {
    UUID other = UUID.randomUUID();

    JsonNode documents =
        parametersOf(bare(List.of(new DocumentRange(DOCUMENT, 2, null), new DocumentRange(other, null, 5))))
            .get("documents");

    assertThat(names(documents.get(0))).containsExactly("document_id", "page_from");
    assertThat(documents.get(0).get("page_from").asInt()).isEqualTo(2);
    assertThat(names(documents.get(1))).containsExactly("document_id", "page_to");
    assertThat(documents.get(1).get("page_to").asInt()).isEqualTo(5);
  }

  @Test
  void theDocumentsKeepTheOrderTheyWereAskedIn() throws Exception {
    UUID second = UUID.randomUUID();
    UUID third = UUID.randomUUID();

    JsonNode documents =
        parametersOf(
                bare(
                    List.of(
                        new DocumentRange(second, 1, 2),
                        new DocumentRange(DOCUMENT, null, null),
                        new DocumentRange(third, null, null))))
            .get("documents");

    assertThat(documents.get(0).get("document_id").asText()).isEqualTo(second.toString());
    assertThat(documents.get(1).get("document_id").asText()).isEqualTo(DOCUMENT.toString());
    assertThat(documents.get(2).get("document_id").asText()).isEqualTo(third.toString());
  }

  @Test
  void theParametersNeverCarryTheKindNorTheTotal() throws Exception {
    JsonNode parameters = parametersOf(bare(List.of(new DocumentRange(DOCUMENT, null, null))));

    assertThat(parameters.has("kind")).isFalse();
    assertThat(parameters.has("total_questions")).isFalse();
  }

  @Test
  void theParametersSentAgainRebuildTheSameCommandForEveryKey() throws Exception {
    Map<QuestionType, Integer> types = new HashMap<>();
    Arrays.stream(QuestionType.values()).forEach(type -> types.put(type, 10 + type.ordinal()));
    Map<Difficulty, Integer> levels = new HashMap<>();
    Arrays.stream(Difficulty.values()).forEach(level -> levels.put(level, 20 + level.ordinal()));
    List<DocumentRange> documents =
        List.of(new DocumentRange(DOCUMENT, 2, null), new DocumentRange(UUID.randomUUID(), null, 7));
    GenerationSpec spec = spec(types, levels, documents, "listas", "Preguntas cortas");
    ObjectNode retry = json.createObjectNode();
    retry.put("kind", spec.kind().name());
    retry.put("total_questions", spec.plan().total());
    parametersOf(spec).fields().forEachRemaining(field -> retry.set(field.getKey(), field.getValue()));

    GenerationRequestService.Command command =
        json.readValue(retry.toString(), GenerationRequestController.Body.class).toCommand();

    assertThat(command.kind()).isEqualTo(spec.kind());
    assertThat(command.totalQuestions()).isEqualTo(spec.plan().total());
    assertThat(command.typePercent()).isEqualTo(spec.plan().typePercent());
    assertThat(command.difficultyPercent()).isEqualTo(spec.plan().difficultyPercent());
    assertThat(command.documents()).isEqualTo(documents);
    assertThat(command.focusTopic()).isEqualTo("listas");
    assertThat(command.instructions()).isEqualTo("Preguntas cortas");
  }

  @Test
  void theStatusOfAFailedRequestKeepsItsFailureAndCarriesTheParameters() throws Exception {
    var base = GenerationFixtures.request(GenerationStatus.FAILED, 3);
    var failed =
        new GenerationRequest(
            base.id(),
            base.courseCohortId(),
            base.requestedBy(),
            base.spec(),
            new GenerationRequest.State(
                GenerationStatus.FAILED,
                3,
                new GenerationRequest.Failure("INSUFFICIENT_MATERIAL", "No alcanzó"),
                Instant.parse("2026-10-02T10:00:00Z"),
                Instant.parse("2026-10-02T10:05:00Z"),
                Instant.parse("2026-10-02T10:06:00Z")),
            base.trace());

    GenerationRequestController.Status status = GenerationRequestController.Status.of(failed);

    assertThat(status.failureCode()).isEqualTo("INSUFFICIENT_MATERIAL");
    assertThat(status.failureDetail()).isEqualTo("No alcanzó");
    assertThat(status.parameters()).isEqualTo(GenerationRequestController.Parameters.of(base.spec()));
    assertThat(status.parameters().instructions()).isEqualTo("Preguntas cortas");
  }
}
