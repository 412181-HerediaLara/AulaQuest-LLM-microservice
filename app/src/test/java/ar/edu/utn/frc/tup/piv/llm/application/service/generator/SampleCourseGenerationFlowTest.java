package ar.edu.utn.frc.tup.piv.llm.application.service.generator;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.generator.InMemoryGeneratorMaterialAdapter;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.generator.SampleCourseMaterial;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.QuestionModelPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.Difficulty;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.DocumentRange;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.DraftRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ExamPlanner;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GeneratedDraft;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GeneratedQuestion;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationRequestValidator;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GeneratorLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.MaterialDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.MaterialScope;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.PlanRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionAnswer;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionType;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.SourceFragment;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * Flujo completo del generador (plan, selección, generación y validación) sobre el RAG de prueba
 * {@link SampleCourseMaterial}, con un modelo simulado que responde a partir del fragmento recibido.
 */
class SampleCourseGenerationFlowTest {

  private static final long SEED = 11L;
  private static final GeneratorLimits LIMITS = GeneratorLimits.defaults();
  private static final GenerationRequestValidator VALIDATOR = new GenerationRequestValidator(LIMITS);
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final Pattern FRAGMENT = Pattern.compile("<fragmento>\\n(.*?)\\n</fragmento>", Pattern.DOTALL);
  private static final Pattern LONG_WORD = Pattern.compile("\\p{L}{7,}");

  private final InMemoryGeneratorMaterialAdapter material = SampleCourseMaterial.load();

  private GeneratedDraft generate(
      int total, Map<QuestionType, Integer> mix, MaterialDocument... documents) {
    var plan = new ExamPlanner(VALIDATOR).plan(new PlanRequest(total, mix, Map.of(Difficulty.MEDIUM, 100)));
    var scope =
        new MaterialScope(
            Arrays.stream(documents)
                .map(document -> new DocumentRange(document.id(), null, null))
                .toList(),
            null);
    var service =
        new QuestionGenerationService(
            new FragmentSelectionService(material, VALIDATOR),
            new FragmentGroundedModel(),
            new QuestionJsonReader(JSON, LIMITS),
            VALIDATOR);
    return service.generate(new DraftRequest(SampleCourseMaterial.COHORT, scope, plan, SEED, null));
  }

  private static Map<QuestionType, Integer> mix(int mc, int tf, int word, int essay) {
    return Map.of(
        QuestionType.MULTIPLE_CHOICE, mc,
        QuestionType.TRUE_FALSE, tf,
        QuestionType.SHORT_ANSWER, word,
        QuestionType.OPEN_ANSWER, essay);
  }

  @Test
  void twelveQuestionsKeepTheExactMixAndEachOneCitesItsRealFragment() {
    var draft =
        generate(12, mix(50, 25, 17, 8), SampleCourseMaterial.NOTES, SampleCourseMaterial.GUIDE);

    assertThat(draft.failed()).isEmpty();
    Map<QuestionType, Long> byType =
        draft.generated().stream()
            .collect(Collectors.groupingBy(GeneratedQuestion::type, Collectors.counting()));
    assertThat(byType)
        .containsEntry(QuestionType.MULTIPLE_CHOICE, 6L)
        .containsEntry(QuestionType.TRUE_FALSE, 3L)
        .containsEntry(QuestionType.SHORT_ANSWER, 2L)
        .containsEntry(QuestionType.OPEN_ANSWER, 1L);
    Set<SourceFragment> stored =
        Set.copyOf(
            List.of(SampleCourseMaterial.NOTES, SampleCourseMaterial.GUIDE).stream()
                .flatMap(document -> SampleCourseMaterial.fragmentsOf(document).stream())
                .toList());
    assertThat(draft.generated())
        .allSatisfy(question -> assertThat(stored).contains(question.source()));
    assertThat(draft.generated().stream().map(question -> question.source().id()).distinct())
        .hasSize(12);
  }

  @Test
  void aSingleWordAnswerAlwaysAppearsInItsSourceFragment() {
    var draft = generate(4, mix(0, 0, 100, 0), SampleCourseMaterial.NOTES);

    assertThat(draft.failed()).isEmpty();
    assertThat(draft.generated())
        .allSatisfy(
            question -> {
              var word = (QuestionAnswer.SingleWord) question.answer();
              assertThat(question.source().text()).containsIgnoringCase(word.key());
            });
  }

  @Test
  void theQuestionsAreSpreadOverBothDocumentsAndNeverUseOtherMaterial() {
    var draft = generate(8, mix(100, 0, 0, 0), SampleCourseMaterial.NOTES, SampleCourseMaterial.GUIDE);

    var documents =
        draft.generated().stream().map(question -> question.source().documentId()).collect(Collectors.toSet());
    assertThat(documents)
        .containsExactlyInAnyOrder(SampleCourseMaterial.NOTES.id(), SampleCourseMaterial.GUIDE.id());
    assertThat(draft.generated())
        .allSatisfy(
            question ->
                assertThat(question.source().documentName())
                    .doesNotContain("retirado")
                    .doesNotContain("otro curso"));
  }

  @Test
  void fragmentsOfPreviousEvaluationsAreNotReused() {
    var previous = generate(4, mix(100, 0, 0, 0), SampleCourseMaterial.NOTES);
    previous.generated().forEach(question -> material.markUsed(SampleCourseMaterial.COHORT, question.source().id()));

    var next = generate(4, mix(100, 0, 0, 0), SampleCourseMaterial.NOTES);

    var usedBefore = previous.generated().stream().map(question -> question.source().id()).toList();
    assertThat(next.generated())
        .allSatisfy(question -> assertThat(usedBefore).doesNotContain(question.source().id()));
  }

  /** Modelo simulado que arma cada respuesta con el texto del fragmento que recibe en el prompt. */
  private static final class FragmentGroundedModel implements QuestionModelPort {

    @Override
    public ModelInvocationResult ask(String systemPrompt, String userPrompt) {
      String fragment = fragmentOf(userPrompt);
      Function<String, Map<String, Object>> shape = typeOf(userPrompt);
      try {
        return new ModelInvocationResult(
            JSON.writeValueAsString(shape.apply(fragment)), "fake", "fake-gen-v1", 100, 20);
      } catch (JsonProcessingException e) {
        throw new IllegalStateException(e);
      }
    }

    private static String fragmentOf(String userPrompt) {
      Matcher matcher = FRAGMENT.matcher(userPrompt);
      if (!matcher.find()) {
        throw new IllegalStateException("el prompt no trae fragmento");
      }
      return matcher.group(1);
    }

    private static Function<String, Map<String, Object>> typeOf(String userPrompt) {
      if (userPrompt.contains("Tipo: MULTIPLE_CHOICE")) {
        return fragment -> {
          Map<String, Object> question = base("MULTIPLE_CHOICE", "Según el material, ¿qué se afirma?");
          question.put("options", List.of(firstSentence(fragment), "Nada de lo anterior", "Ninguna estructura", "Todo es constante"));
          question.put("correctOptionIndex", 0);
          return question;
        };
      }
      if (userPrompt.contains("Tipo: TRUE_FALSE")) {
        return fragment -> {
          Map<String, Object> question = base("TRUE_FALSE", firstSentence(fragment));
          question.put("correctAnswer", true);
          return question;
        };
      }
      if (userPrompt.contains("Tipo: SHORT_ANSWER")) {
        return fragment -> {
          Matcher word = LONG_WORD.matcher(fragment);
          Map<String, Object> question = base("SHORT_ANSWER", "¿Qué palabra completa la idea del material?");
          question.put("correctAnswer", word.find() ? word.group() : fragment);
          return question;
        };
      }
      return fragment -> {
        Map<String, Object> question = base("OPEN_ANSWER", "Explicá con tus palabras lo que dice el material.");
        question.put("expectedAnswer", "La respuesta debe retomar que " + firstSentence(fragment));
        return question;
      };
    }

    private static Map<String, Object> base(String type, String statement) {
      Map<String, Object> question = new LinkedHashMap<>();
      question.put("type", type);
      question.put("statement", statement);
      return question;
    }

    private static String firstSentence(String fragment) {
      int end = fragment.indexOf(';');
      return end > 0 ? fragment.substring(0, end) : fragment;
    }
  }
}
