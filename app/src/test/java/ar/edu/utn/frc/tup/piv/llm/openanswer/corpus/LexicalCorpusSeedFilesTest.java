package ar.edu.utn.frc.tup.piv.llm.openanswer.corpus;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.openanswer.corpus.LexicalCorpus.Case;
import ar.edu.utn.frc.tup.piv.llm.openanswer.corpus.LexicalCorpus.Kind;
import ar.edu.utn.frc.tup.piv.llm.openanswer.corpus.LexicalCorpus.Language;
import ar.edu.utn.frc.tup.piv.llm.openanswer.corpus.LexicalCorpus.Question;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Reglas del acervo léxico, que corren siempre en CI: tamaño, cada tema en los tres idiomas y en un solo set,
 * un caso de cada tipo por pregunta y el nivel esperado que corresponde al tipo.
 */
class LexicalCorpusSeedFilesTest {

  private static final Map<String, Question> QUESTIONS = LexicalCorpus.questions();
  private static final List<Case> PRACTICE = LexicalCorpus.practice();
  private static final List<Case> EXAM = LexicalCorpus.exam();

  private static List<Case> all() {
    return Stream.concat(PRACTICE.stream(), EXAM.stream()).toList();
  }

  @Test
  void theSetHasItsSizeAndEveryQuestionIsInOneSetOnly() {
    assertThat(QUESTIONS).hasSize(18);
    assertThat(PRACTICE).hasSize(120);
    assertThat(EXAM).hasSize(60);
    assertThat(PRACTICE).allMatch(c -> "practice".equals(QUESTIONS.get(c.question()).set()));
    assertThat(EXAM).allMatch(c -> "exam".equals(QUESTIONS.get(c.question()).set()));
  }

  @Test
  void idsAreUniqueAndFollowTheirSetAndLanguage() {
    assertThat(PRACTICE).extracting(Case::id).allMatch(id -> id.matches("lp-\\d{3}")).doesNotHaveDuplicates();
    assertThat(EXAM).extracting(Case::id).allMatch(id -> id.matches("le-\\d{3}")).doesNotHaveDuplicates();
    for (Question q : QUESTIONS.values()) {
      assertThat(q.id()).as(q.id()).matches("lx\\d{2}-(es|en|pt)")
          .endsWith("-" + q.language().name().toLowerCase(Locale.ROOT));
    }
  }

  @Test
  void everyTopicIsInTheThreeLanguagesAndInOneSet() {
    Map<String, List<Question>> byTopic = QUESTIONS.values().stream()
        .collect(Collectors.groupingBy(Question::topic));
    assertThat(byTopic).hasSize(6);
    byTopic.forEach((topic, questions) -> {
      assertThat(questions).as(topic).extracting(Question::language)
          .containsExactlyInAnyOrder(Language.values());
      assertThat(questions).as(topic).extracting(Question::set).containsOnly(questions.get(0).set());
    });
    assertThat(byTopic.values()).filteredOn(q -> "exam".equals(q.get(0).set())).hasSize(2);
  }

  @Test
  void everyQuestionHasItsTextsAndOneAnswerOfEachKind() {
    Map<String, List<Case>> byQuestion = all().stream().collect(Collectors.groupingBy(Case::question));
    assertThat(byQuestion.keySet()).containsExactlyInAnyOrderElementsOf(QUESTIONS.keySet());
    byQuestion.forEach((question, cases) -> assertThat(cases).as(question).extracting(Case::kind)
        .containsExactlyInAnyOrder(Kind.values()));
    for (Question q : QUESTIONS.values()) {
      assertThat(q.statement()).as(q.id()).isNotBlank();
      assertThat(q.referenceAnswer()).as(q.id()).isNotBlank();
      assertThat(q.references()).as(q.id()).isNotEmpty().allMatch(text -> !text.isBlank());
    }
  }

  @Test
  void theExpectedLevelMatchesTheKind() {
    for (Case c : all()) {
      assertThat(c.expectedLevel()).as(c.id()).isEqualTo(c.kind().expected());
      assertThat(c.answer()).as(c.id()).isNotBlank();
      assertThat(c.notes()).as(c.id()).isNotBlank();
    }
  }

  @Test
  void noAnswerIsRepeated() {
    assertThat(all()).extracting(c -> normalized(c.answer())).doesNotHaveDuplicates();
    Set<String> kinds = Arrays.stream(Kind.values()).map(Enum::name).collect(Collectors.toSet());
    assertThat(kinds).hasSize(10);
  }

  private static String normalized(String text) {
    return text.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").strip();
  }
}
