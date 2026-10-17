package ar.edu.utn.frc.tup.piv.llm.domain.tutor.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class RulesTutorTest {
  private static final String RECURSIVE =
      "public int factorial(int n) {\n  if (n <= 1) { return 1; }\n  return n * factorial(n - 1);\n}";
  private static final Pattern CODE_LIKE =
      Pattern.compile("[{};]|\\breturn\\b|\\bpublic\\b|==|\\+\\+|`");

  private final RulesTutor tutor = new RulesTutor();
  private final RulesConceptDetector detector = new RulesConceptDetector();

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        "Mi función recursiva nunca termina | RECURSION",
        "Me tira NullPointerException | NULL_VALUES",
        "No entiendo el índice del arreglo | ARRAYS",
        "Cómo recorro el ArrayList | COLLECTIONS",
        "Comparo dos String y no anda | STRINGS",
        "Mi ciclo no para nunca | LOOPS",
        "No entra al if | CONDITIONS",
        "Me salta una excepción | EXCEPTIONS",
        "Qué tiene que devolver | RETURN_VALUES",
        "No sé qué parámetro pasarle | METHODS",
        "Divido dos enteros y da mal | TYPES",
        "No sé qué poner en el constructor | OBJECTS"
      })
  void recognizesEachConceptFromTheMessage(String message, RulesConcept expected) {
    assertThat(detector.detect(message, "low", null)).contains(expected);
  }

  @Test
  void ignoresAccentsAndCase() {
    assertThat(detector.detect("RECURSIÓN", "low", null)).contains(RulesConcept.RECURSION);
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {"   ", "no me sale el ejercicio"})
  void aVagueMessageWithoutReferenceHasNoConcept(String message) {
    assertThat(detector.detect(message, "low", null)).isEmpty();
  }

  @Test
  void theMessageWinsOverTheReference() {
    assertThat(detector.detect("mi ciclo no para", "low", RECURSIVE)).contains(RulesConcept.LOOPS);
  }

  @ParameterizedTest
  @ValueSource(strings = {"low", "medium"})
  void aVagueMessageUsesTheReferenceBelowHighRisk(String risk) {
    assertThat(detector.detect("no me sale", risk, RECURSIVE)).contains(RulesConcept.RECURSION);
  }

  @Test
  void highRiskNeverUsesTheReference() {
    assertThat(detector.detect("no me sale", "high", RECURSIVE)).isEmpty();
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        "List<Integer> numeros = new ArrayList<>(); | COLLECTIONS",
        "int[] datos = new int[3]; | ARRAYS",
        "String nombre = \"a\"; | STRINGS",
        "for (int i = 0; i < 3; i++) { x++; } | LOOPS",
        "if (x > 3) { y = 1; } | CONDITIONS"
      })
  void recognizesTheMainConceptOfTheReference(String reference, RulesConcept expected) {
    assertThat(detector.fromReference(reference)).contains(expected);
  }

  @Test
  void aMethodCalledFromAnotherMethodIsNotRecursion() {
    String code = "int doble(int x) { return x * 2; }\nint usar(int y) { return doble(y); }";

    assertThat(detector.fromReference(code)).isEmpty();
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {"x = 1;"})
  void aReferenceWithoutKnownStructureHasNoConcept(String reference) {
    assertThat(detector.fromReference(reference)).isEmpty();
  }

  @Test
  void theFirstReplyOfAConceptIsItsFirstQuestion() {
    var reply = tutor.answer(turn("mi función recursiva no termina", List.of()));

    assertThat(reply.concept()).contains(RulesConcept.RECURSION);
    assertThat(reply.level()).isZero();
    assertThat(reply.text()).isEqualTo(RulesConcept.RECURSION.questions().get(0));
  }

  @Test
  void repeatingTheConceptGoesDownOneLevelEachTime() {
    List<String> previous = new ArrayList<>();
    for (int level = 0; level < RulesConcept.LOOPS.questions().size(); level++) {
      var reply = tutor.answer(turn("mi ciclo no para", previous));
      assertThat(reply.text()).isEqualTo(RulesConcept.LOOPS.questions().get(level));
      previous.add(reply.text());
    }
  }

  @Test
  void anExhaustedConceptContinuesWithTheScript() {
    List<String> previous = new ArrayList<>(RulesConcept.LOOPS.questions());

    var first = tutor.answer(turn("mi ciclo no para", previous));
    previous.add(first.text());
    var second = tutor.answer(turn("mi ciclo no para", previous));

    assertThat(first.concept()).isEmpty();
    assertThat(first.text()).isEqualTo(RulesTutor.SCRIPT.get(0));
    assertThat(second.text()).isEqualTo(RulesTutor.SCRIPT.get(1));
  }

  @Test
  void changingConceptStartsAgainAtTheFirstLevel() {
    List<String> previous = List.of(RulesConcept.LOOPS.questions().get(0));

    var reply = tutor.answer(turn("y el índice del arreglo?", previous));

    assertThat(reply.text()).isEqualTo(RulesConcept.ARRAYS.questions().get(0));
  }

  @Test
  void withoutAConceptTheScriptAdvancesAndStartsOver() {
    List<String> previous = new ArrayList<>();
    for (int i = 0; i < RulesTutor.SCRIPT.size() + 1; i++) {
      var reply = tutor.answer(turn("no me sale", previous));
      assertThat(reply.text()).isEqualTo(RulesTutor.SCRIPT.get(i % RulesTutor.SCRIPT.size()));
      previous.add(reply.text());
    }
  }

  @Test
  void theSameInputAlwaysGivesTheSameQuestion() {
    var previous = List.of(RulesConcept.RECURSION.questions().get(0));

    assertThat(tutor.answer(turn("recursión otra vez", previous)))
        .isEqualTo(tutor.answer(turn("recursión otra vez", previous)));
  }

  @Test
  void anUnknownPreviousReplyDoesNotBreakTheTurn() {
    var reply = tutor.answer(new RulesTutor.Turn("no me sale", "low", null, null));

    assertThat(reply.text()).isEqualTo(RulesTutor.SCRIPT.get(0));
    assertThat(tutor.answer(turn("mi ciclo", List.of("texto que no es del catálogo"))).level())
        .isZero();
  }

  @Test
  void noQuestionOfTheCatalogLooksLikeCode() {
    List<String> all = new ArrayList<>(RulesTutor.SCRIPT);
    for (RulesConcept concept : RulesConcept.values()) {
      assertThat(concept.questions()).hasSize(4).doesNotHaveDuplicates();
      all.addAll(concept.questions());
    }

    assertThat(all)
        .doesNotHaveDuplicates()
        .allSatisfy(q -> assertThat(CODE_LIKE.matcher(q).find()).as(q).isFalse());
  }

  @Test
  void aReplyNeverContainsTheReference() {
    var reply = tutor.answer(new RulesTutor.Turn("no me sale", "low", RECURSIVE, List.of()));

    assertThat(reply.text()).doesNotContain("factorial", "n - 1");
    assertThat(reply.concept()).isEqualTo(Optional.of(RulesConcept.RECURSION));
  }

  private static RulesTutor.Turn turn(String message, List<String> previous) {
    return new RulesTutor.Turn(message, "low", null, previous);
  }
}
