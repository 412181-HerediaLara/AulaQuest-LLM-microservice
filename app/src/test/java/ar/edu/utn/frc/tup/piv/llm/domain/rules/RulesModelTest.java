package ar.edu.utn.frc.tup.piv.llm.domain.rules;

import static ar.edu.utn.frc.tup.piv.llm.domain.rules.ChatFixtures.T0;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class RulesModelTest {

  @Test
  void aTurnNormalizesRoleAndOutcomeAndNeverHasNullText() {
    var turn = new ChatTurn(" Student ", null, null, "BLOCKED");
    assertThat(turn.isStudent()).isTrue();
    assertThat(turn.isTutor()).isFalse();
    assertThat(turn.isBlocked()).isTrue();
    assertThat(turn.isUsable()).isTrue();
    assertThat(turn.content()).isEmpty();
    assertThat(new ChatTurn(null, "x", null, "unavailable").isUsable()).isFalse();
    assertThat(new ChatTurn("tutor", "x", null, null).isTutor()).isTrue();
  }

  @Test
  void unavailableTurnsAreNotEvidence() {
    var chat =
        new ChatEvidence(
            List.of(
                new ChatTurn("student", "uno", T0, "completed"),
                new ChatTurn("student", "dos", T0, "unavailable"),
                new ChatTurn("student", "tres", T0, "blocked")));
    assertThat(chat.studentTexts()).containsExactly("uno", "tres");
    assertThat(chat.blockedTurns()).isEqualTo(1);
    assertThat(new ChatEvidence(null).turns()).isEmpty();
  }

  @Test
  void exchangesPairEachMessageWithThePreviousTutorReply() {
    var chat = ChatFixtures.goodChat();
    var exchanges = chat.exchanges();
    assertThat(exchanges).hasSize(4);
    assertThat(exchanges.get(0).hasTutorBefore()).isFalse();
    assertThat(exchanges.get(0).hasTimes()).isFalse();
    assertThat(exchanges.get(1).hasTimes()).isTrue();
  }

  @Test
  void paramsDropBlanksDuplicatesLongTermsAndExcess() {
    var terms = new ArrayList<String>();
    terms.add(null);
    terms.add("  ");
    terms.add(" bucle ");
    terms.add("bucle");
    terms.add("x".repeat(RuleParams.MAX_TERM_LENGTH + 1));
    for (int i = 0; i < RuleParams.MAX_TERMS + 10; i++) {
      terms.add("termino" + i);
    }
    var params = new RuleParams(terms);
    assertThat(params.domainTerms()).hasSize(RuleParams.MAX_TERMS);
    assertThat(params.domainTerms().get(0)).isEqualTo("bucle");
    assertThat(new RuleParams(null).domainTerms()).isEmpty();
  }

  @Test
  void aRubricKeyIsLowercased() {
    assertThat(new RubricWeight(" Clarity ", BigDecimal.TEN).key()).isEqualTo("clarity");
    assertThat(new RubricWeight(null, BigDecimal.TEN).key()).isEmpty();
  }

  @Test
  void rescaledWeightsAlwaysSumOneHundred() {
    Map<String, BigDecimal> weights = new LinkedHashMap<>();
    weights.put("a", BigDecimal.valueOf(30));
    weights.put("b", BigDecimal.valueOf(30));
    weights.put("c", BigDecimal.valueOf(30));
    var scaled = WeightRedistribution.rescale(weights);
    assertThat(scaled.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add))
        .isEqualByComparingTo("100");
    assertThat(WeightRedistribution.rescale(new LinkedHashMap<>())).isEmpty();
  }

  @Test
  void aCleanChatIsNotStuffed() {
    assertThat(StuffingGuard.isStuffed(ChatFixtures.goodChat())).isFalse();
    assertThat(StuffingGuard.isStuffed(new ChatEvidence(List.of()))).isFalse();
  }

  @Test
  void aSingleDominantWordIsStuffing() {
    String dominant = ("bucle " + "uno dos tres cuatro cinco seis siete ocho nueve diez ".repeat(1)).repeat(2);
    var dominantChat = ChatFixtures.chat(ChatFixtures.student(("bucle ".repeat(20)) + dominant, 0));
    assertThat(StuffingGuard.isStuffed(dominantChat)).isTrue();
  }

  @Test
  void aTurnWithoutOutcomeCountsAsUsable() {
    var legacy = new ChatEvidence(List.of(new ChatTurn("student", "hola tutor", T0, null)));
    assertThat(legacy.studentTurns()).hasSize(1);
  }

  @Test
  void measurementChecklistsAreImmutableCopies() {
    var source = new ArrayList<>(List.of(new EvidenceItem("s", true, "1 de 1")));
    var measured = new Measurement.Measured(80, source);
    source.clear();
    assertThat(measured.checklist()).hasSize(1);
  }
}
