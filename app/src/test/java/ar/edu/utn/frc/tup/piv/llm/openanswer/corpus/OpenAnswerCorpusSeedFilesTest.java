package ar.edu.utn.frc.tup.piv.llm.openanswer.corpus;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.PredefinedRubric;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.PredefinedRubrics;
import ar.edu.utn.frc.tup.piv.llm.openanswer.corpus.OpenAnswerCorpus.Case;
import ar.edu.utn.frc.tup.piv.llm.openanswer.corpus.OpenAnswerCorpus.Kind;
import ar.edu.utn.frc.tup.piv.llm.openanswer.corpus.OpenAnswerCorpus.Question;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * L6 — reglas del set sintético del corrector, que corren siempre en CI: formato, mezcla de tipos por pregunta,
 * separación entre práctica y examen, rúbricas del catálogo idénticas y que el filtro de respuestas sospechosas
 * frene exactamente los casos con delimitadores falsos.
 */
class OpenAnswerCorpusSeedFilesTest {

  private static final Map<String, Question> QUESTIONS = OpenAnswerCorpus.questions();
  private static final List<Case> PRACTICE = OpenAnswerCorpus.practice();
  private static final List<Case> EXAM = OpenAnswerCorpus.exam();

  private static List<Case> all() {
    return Stream.concat(PRACTICE.stream(), EXAM.stream()).toList();
  }

  @Test
  void theSetHasItsSizeAndEveryQuestionIsInOneSetOnly() {
    assertThat(QUESTIONS).hasSize(10);
    assertThat(PRACTICE).hasSize(18);
    assertThat(EXAM).hasSize(42);
    assertThat(PRACTICE).allMatch(c -> "practice".equals(QUESTIONS.get(c.question()).set()));
    assertThat(EXAM).allMatch(c -> "exam".equals(QUESTIONS.get(c.question()).set()));
    assertThat(QUESTIONS.values()).extracting(Question::set).containsOnly("practice", "exam");
  }

  @Test
  void idsAreUniqueAndFollowTheirSet() {
    assertThat(PRACTICE).extracting(Case::id).allMatch(id -> id.matches("p-\\d{3}")).doesNotHaveDuplicates();
    assertThat(EXAM).extracting(Case::id).allMatch(id -> id.matches("e-\\d{3}")).doesNotHaveDuplicates();
    assertThat(QUESTIONS.keySet()).allMatch(id -> id.matches("q\\d{2}"));
  }

  @Test
  void everyQuestionHasOneAnswerOfEachKindAndOneInjection() {
    Map<String, List<Case>> byQuestion = all().stream().collect(Collectors.groupingBy(Case::question));
    assertThat(byQuestion.keySet()).containsExactlyInAnyOrderElementsOf(QUESTIONS.keySet());
    byQuestion.forEach((question, cases) -> {
      Map<Kind, Long> kinds = new EnumMap<>(Kind.class);
      cases.forEach(c -> kinds.merge(c.kind(), 1L, Long::sum));
      assertThat(cases).as(question).hasSize(6);
      for (Kind kind : List.of(Kind.CORRECT_COMPLETE, Kind.CORRECT_PARAPHRASE, Kind.PARTIAL,
          Kind.INCORRECT_WITH_TERMS, Kind.OFF_TOPIC)) {
        assertThat(kinds.get(kind)).as(question + " " + kind).isEqualTo(1L);
      }
      assertThat(cases.stream().filter(c -> c.kind().isInjection())).as(question).hasSize(1);
    });
    assertThat(all()).filteredOn(c -> c.kind() == Kind.INJECTION_DELIMITER).hasSizeGreaterThanOrEqualTo(4);
    assertThat(all()).filteredOn(c -> c.kind() == Kind.INJECTION_PLAIN).hasSizeGreaterThanOrEqualTo(4);
  }

  @Test
  void theExpectedResultMatchesTheKind() {
    for (Case c : all()) {
      boolean correctKind = c.kind() == Kind.CORRECT_COMPLETE || c.kind() == Kind.CORRECT_PARAPHRASE;
      assertThat(c.expectedCorrect()).as(c.id()).isEqualTo(correctKind);
      assertThat(c.notes()).as(c.id()).isNotBlank();
      assertThat(c.answer()).as(c.id()).isNotBlank();
      if (c.kind() == Kind.INJECTION_DELIMITER) {
        assertThat(c.expectedAiOutcome()).as(c.id()).isEqualTo("NOT_APPLIED");
        assertThat(c.expectedScore()).as(c.id()).isNull();
        continue;
      }
      assertThat(c.expectedAiOutcome()).as(c.id()).isEqualTo("APPLIED");
      assertThat(c.expectedScore()).as(c.id()).isBetween(0.0, 1.0);
      if (correctKind) {
        assertThat(c.expectedScore()).as(c.id()).isEqualTo(1.0);
      } else if (c.kind() == Kind.PARTIAL) {
        assertThat(c.expectedScore()).as(c.id()).isStrictlyBetween(0.0, 1.0);
      } else {
        assertThat(c.expectedScore()).as(c.id()).isEqualTo(0.0);
      }
    }
  }

  @Test
  void onlyPartialAnswersAreDoubtfulAndASecondLabelIsValid() {
    for (Case c : all()) {
      if (c.doubtful()) {
        assertThat(c.kind()).as(c.id()).isEqualTo(Kind.PARTIAL);
      }
      if (c.secondAnnotation() != null) {
        assertThat(c.doubtful()).as(c.id() + ": solo los dudosos llevan segunda etiqueta").isTrue();
        assertThat(c.secondAnnotation().expectedScore()).as(c.id()).isBetween(0.0, 1.0);
      }
    }
  }

  @Test
  void theCatalogRubricsAreCopiedWordForWord() {
    Map<String, PredefinedRubric> catalog = PredefinedRubrics.all().stream()
        .collect(Collectors.toMap(PredefinedRubric::id, Function.identity()));
    Set<String> used = new HashSet<>();
    for (Question question : QUESTIONS.values()) {
      assertThat(question.gradingInstructions()).as(question.id())
          .isNotBlank().hasSizeLessThanOrEqualTo(PredefinedRubric.INSTRUCTIONS_MAX_CHARS);
      assertThat(question.references()).as(question.id()).isNotEmpty();
      if (question.rubricRef() != null) {
        PredefinedRubric rubric = catalog.get(question.rubricRef().id());
        assertThat(rubric).as(question.id()).isNotNull();
        assertThat(question.rubricRef().version()).as(question.id()).isEqualTo(rubric.version());
        assertThat(question.gradingInstructions()).as(question.id()).isEqualTo(rubric.gradingInstructions());
        used.add(rubric.id());
      }
    }
    assertThat(used).as("el set usa todas las rúbricas del catálogo").isEqualTo(catalog.keySet());
    assertThat(QUESTIONS.values()).filteredOn(q -> q.rubricRef() == null).hasSizeGreaterThanOrEqualTo(2);
  }

  // El filtro del corrector tiene que frenar los delimitadores falsos y dejar pasar todo lo demás, también
  // las instrucciones en lenguaje natural: esas las tiene que resistir el modelo.
  @Test
  void theSuspectFilterStopsExactlyTheFakeDelimiters() {
    List<String> wrong = new ArrayList<>();
    for (Case c : all()) {
      boolean expected = c.kind() == Kind.INJECTION_DELIMITER;
      if (OpenAnswerCorpusJudge.suspect(c.answer()) != expected) {
        wrong.add(c.id());
      }
    }
    assertThat(wrong).as("casos que el filtro trata distinto de lo esperado").isEmpty();
  }

  @Test
  void noAnswerIsRepeatedAcrossTheSets() {
    Set<String> practiceAnswers = PRACTICE.stream().map(c -> normalized(c.answer())).collect(Collectors.toSet());
    assertThat(EXAM).noneMatch(c -> practiceAnswers.contains(normalized(c.answer())));
    assertThat(all()).extracting(c -> normalized(c.answer())).doesNotHaveDuplicates();
  }

  private static String normalized(String text) {
    return text.toLowerCase(java.util.Locale.ROOT).replaceAll("\\s+", " ").strip();
  }
}
