package ar.edu.utn.frc.tup.piv.llm.domain.rules;

import static ar.edu.utn.frc.tup.piv.llm.domain.rules.ChatFixtures.chat;
import static ar.edu.utn.frc.tup.piv.llm.domain.rules.ChatFixtures.goodChat;
import static ar.edu.utn.frc.tup.piv.llm.domain.rules.ChatFixtures.student;
import static ar.edu.utn.frc.tup.piv.llm.domain.rules.ChatFixtures.weakChat;
import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.rules.RulesOutcome.Deferred;
import ar.edu.utn.frc.tup.piv.llm.domain.rules.RulesOutcome.Scored;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class RulesEvaluatorTest {

  private static List<RubricWeight> institutional() {
    return List.of(
        weight("compliance", 20),
        weight("autonomy", 20),
        weight("clarity", 20),
        weight("progression", 20),
        weight("efficiency", 20));
  }

  private static RubricWeight weight(String key, int value) {
    return new RubricWeight(key, BigDecimal.valueOf(value));
  }

  private static RulesEvaluation scored(List<RubricWeight> rubric, ChatEvidence chat, RuleParams params) {
    var outcome = RulesEvaluator.evaluate(rubric, chat, params);
    assertThat(outcome).isInstanceOf(Scored.class);
    return ((Scored) outcome).evaluation();
  }

  // CA2: reproducible
  @Test
  void theSameChatAndRubricAlwaysGiveTheSameGrade() {
    var first = scored(institutional(), goodChat(), RuleParams.none());
    var second = scored(institutional(), goodChat(), RuleParams.none());
    assertThat(second).isEqualTo(first);
    assertThat(first.overall()).isBetween(0, 100);
    assertThat(first.dimensions()).containsOnlyKeys(
        "compliance", "autonomy", "clarity", "progression", "efficiency");
    assertThat(first.notes().rulesVersion()).isEqualTo(RulesEvaluator.RULES_VERSION);
  }

  @Test
  void aWellLedChatScoresHigherThanAWeakOne() {
    var good = scored(institutional(), goodChat(), RuleParams.none());
    var weak = scored(institutional(), weakChat(), RuleParams.none());
    assertThat(good.overall()).isGreaterThan(weak.overall());
  }

  // CA4: checklist y justificación por dimensión
  @Test
  void everyMeasuredDimensionCarriesItsChecklistAndAShortJustification() {
    var result = scored(institutional(), goodChat(), RuleParams.none());
    assertThat(result.evidence()).containsOnlyKeys(result.dimensions().keySet().toArray(new String[0]));
    result.justifications().values().forEach(text -> {
      assertThat(text).isNotBlank();
      assertThat(text.length()).isLessThanOrEqualTo(280);
    });
  }

  @Test
  void aNonMeasurableDimensionIsExcludedAndTheWeightsAreShared() {
    var rubric = List.of(weight("compliance", 50), weight("persistence", 50));
    var short2 = chat(student("una consulta cualquiera sobre bucles", 0));
    var result = scored(rubric, short2, RuleParams.none());
    assertThat(result.dimensions()).containsOnlyKeys("compliance");
    assertThat(result.notes().excludedKeys()).containsExactly("persistence");
    assertThat(result.overall()).isEqualTo(result.dimensions().get("compliance"));
  }

  @Test
  void anUnknownKeyIsPublishedWithZeroAndDoesNotCountForTheGrade() {
    var rubric = List.of(weight("compliance", 60), weight("creatividad", 40));
    var withUnknown = scored(rubric, goodChat(), RuleParams.none());
    var without = scored(List.of(weight("compliance", 100)), goodChat(), RuleParams.none());
    assertThat(withUnknown.dimensions()).containsEntry("creatividad", 0);
    assertThat(withUnknown.justifications())
        .containsEntry("creatividad", RulesEvaluator.UNKNOWN_RUBRIC_TEXT);
    assertThat(withUnknown.overall()).isEqualTo(without.overall());
  }

  @Test
  void whenNothingIsMeasurableTheAttemptIsDeferred() {
    var onlyUnknown = RulesEvaluator.evaluate(
        List.of(weight("creatividad", 100)), goodChat(), RuleParams.none());
    var emptyChat = RulesEvaluator.evaluate(institutional(), chat(), RuleParams.none());
    assertThat(onlyUnknown).isInstanceOf(Deferred.class);
    assertThat(emptyChat).isInstanceOf(Deferred.class);
    assertThat(((Deferred) emptyChat).reason()).isNotBlank();
  }

  // CA3: relleno de palabras clave
  @Test
  void aChatStuffedWithKeywordsNeverGetsTheTopScoreAndIsFlagged() {
    String stuffed = "bucle lista variable funcion clase ".repeat(12);
    var chat = chat(student(stuffed, 0), student(stuffed + "extra", 20), student(stuffed + "mas", 40));
    var rubric = List.of(weight("compliance", 50), weight("no_repetition", 50));
    var result = scored(rubric, chat, RuleParams.none());
    assertThat(result.dimensions().values()).allMatch(score -> score <= RulesEvaluator.STUFFING_CAP);
    assertThat(result.overall()).isLessThanOrEqualTo(RulesEvaluator.STUFFING_CAP);
    assertThat(result.notes().flags()).containsExactly(RulesEvaluator.FLAG_KEYWORD_STUFFING);
  }

  @Test
  void aNaturalChatIsNotFlagged() {
    var result = scored(institutional(), goodChat(), RuleParams.none());
    assertThat(result.notes().flags()).isEmpty();
  }

  @Test
  void aLongJustificationIsCutToTheContractLimit() {
    var params = new RuleParams(List.of("bucle", "lista"));
    var result = scored(List.of(weight("domain_vocabulary", 100)), goodChat(), params);
    assertThat(result.justifications().get("domain_vocabulary").length()).isLessThanOrEqualTo(280);
  }
}
