package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import static ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringFixtures.dimension;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationVerdictProperties;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.GoldenSetProposalProperties;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorAuthoringModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.ProposedCaseScorer;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.GoldenSetProposalInput;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.GoldenSetProposalResult;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidAuthoringOutputException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ProposedGoldenCase;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.TargetMode;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.TargetScorePlan;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Golden set asistido: el vector objetivo es la referencia; el evaluador solo pone el ensayo. */
class GoldenSetProposalTaskTest {
  private static final long SEED = 42L;
  private static final List<String> KEYS = List.of("autonomia", "claridad");
  private static final String GOOD = "{\"transcript\":[{\"role\":\"STUDENT\",\"content\":\"no sé\"},"
      + "{\"role\":\"TUTOR\",\"content\":\"¿qué probaste?\"}],"
      + "\"score_justifications\":{\"autonomia\":\"pide todo\",\"claridad\":\"confuso\"}}";
  private static final Map<String, Integer> REHEARSAL = Map.of("autonomia", 20, "claridad", 35);

  private final ObjectMapper mapper = new ObjectMapper();
  private final EvaluatorAuthoringModelPort model = mock(EvaluatorAuthoringModelPort.class);
  private final ProposedCaseScorer scorer = mock(ProposedCaseScorer.class);
  // Sin regeneraciones: el comportamiento de antes del filtro.
  private final GoldenSetProposalTask task = taskWith(0);

  private GoldenSetProposalTask taskWith(int maxRegenerations) {
    return new GoldenSetProposalTask(model, scorer, mapper, new GoldenSetProposalProperties(maxRegenerations),
        new CalibrationVerdictProperties(BigDecimal.valueOf(5), 10, 20));
  }

  private static Map<String, Integer> shifted(Map<String, Integer> target, int by) {
    Map<String, Integer> moved = new LinkedHashMap<>();
    target.forEach((key, value) -> moved.put(key, value >= 50 ? value - by : value + by));
    return moved;
  }

  private static String variant(String student) {
    return GOOD.replace("no sé", student);
  }

  private String input(int count) throws Exception {
    return mapper.writeValueAsString(new GoldenSetProposalInput("Mirá la autonomía", "Sumá una lista", "ch-1",
        List.of(dimension("autonomia", 60), dimension("claridad", 40)), count));
  }

  private void reply(String text) {
    when(model.ask(anyString(), anyString())).thenReturn(new ModelInvocationResult(text, "fake", "fake-model"));
    when(scorer.score(anyList(), anyString(), anyList(), anyString())).thenReturn(REHEARSAL);
  }

  @Test
  void theReferenceIsTheTargetVectorAndTheRehearsalIsKeptApart() throws Exception {
    reply(GOOD);
    List<Map<String, Integer>> targets = TargetScorePlan.plan(KEYS, 4, SEED);

    var result = mapper.readValue(task.run(input(4), SEED), GoldenSetProposalResult.class);

    assertThat(task.kind()).isEqualTo(AuthoringJobKind.GOLDEN_SET_PROPOSAL);
    assertThat(result.cases()).hasSize(4);
    for (int i = 0; i < 4; i++) {
      var proposed = result.cases().get(i);
      assertThat(proposed.referenceScores()).isEqualTo(targets.get(i));
      assertThat(proposed.referenceSource()).isEqualTo(ProposedGoldenCase.TARGET_SOURCE);
      assertThat(proposed.targetLevel()).isEqualTo(TargetScorePlan.levelOf(targets.get(i)));
      assertThat(proposed.rehearsalScores()).isEqualTo(REHEARSAL);
      assertThat(proposed.scoreJustifications()).containsEntry("autonomia", "pide todo");
    }
    assertThat(result.challengeStatement()).isEqualTo("Sumá una lista");
    assertThat(result.externalChallengeId()).isEqualTo("ch-1");
    assertThat(result.provenance()).isEqualTo(
        new GoldenSetProposalResult.Provenance(GoldenSetProposalTask.GENERATOR_VERSION, "fake-model"));
    assertThat(GoldenSetProposalTask.GENERATOR_VERSION).isEqualTo("golden-case-v5");
  }

  @Test
  void eachCaseAsksForItsOwnTargetAndTheV5Template() throws Exception {
    reply(GOOD);
    List<Map<String, Integer>> targets = TargetScorePlan.plan(KEYS, 3, SEED);

    task.run(input(3), SEED);

    var user = ArgumentCaptor.forClass(String.class);
    verify(model, times(3)).ask(contains("TAREA: CASO_GOLDEN_SET_V5"), user.capture());
    verify(model, times(3)).ask(contains("cada evidencia en español"), anyString());
    verify(model, times(3)).ask(contains("Dejá sin traducir los roles STUDENT y TUTOR, las claves del JSON"),
        anyString());
    assertThat(user.getAllValues().get(1)).contains("<enunciado>\nSumá una lista").contains("CLAVES: autonomia,claridad")
        .contains("OBJETIVO: " + mapper.writeValueAsString(targets.get(1)));
    assertThat(user.getAllValues().get(1)).doesNotContain("NIVEL:");
    verify(scorer, times(3)).score(anyList(), eq("Sumá una lista"), anyList(), eq("Mirá la autonomía"));
  }

  @Test
  void theScoresTheModelReturnsAreIgnoredAsReference() throws Exception {
    reply(GOOD.replace("\"score_justifications\"", "\"reference_scores\":{\"autonomia\":99,\"claridad\":99},"
        + "\"score_justifications\""));
    List<Map<String, Integer>> targets = TargetScorePlan.plan(KEYS, 1, SEED);

    var result = mapper.readValue(task.run(input(1), SEED), GoldenSetProposalResult.class);

    assertThat(result.cases().get(0).referenceScores()).isEqualTo(targets.get(0)).doesNotContainValue(99);
    assertThat(result.cases().get(0).rehearsalScores()).isEqualTo(REHEARSAL);
  }

  @Test
  void aRehearsalThatIsEmptyNeverReplacesTheReference() throws Exception {
    reply(GOOD);
    when(scorer.score(anyList(), anyString(), anyList(), anyString())).thenReturn(Map.of());
    List<Map<String, Integer>> targets = TargetScorePlan.plan(KEYS, 2, SEED);

    var result = mapper.readValue(task.run(input(2), SEED), GoldenSetProposalResult.class);

    for (int i = 0; i < 2; i++) {
      assertThat(result.cases().get(i).referenceScores()).isEqualTo(targets.get(i));
      assertThat(result.cases().get(i).rehearsalScores()).isEmpty();
      assertThat(result.cases().get(i).referenceSource()).isEqualTo(ProposedGoldenCase.TARGET_SOURCE);
    }
  }

  @Test
  void anEvaluatorThatDoesNotCoverTheRubricKeysRejectsTheCase() throws Exception {
    reply(GOOD);
    when(scorer.score(anyList(), anyString(), anyList(), anyString())).thenReturn(Map.of("autonomia", 20));

    assertThatThrownBy(() -> task.run(input(1), SEED)).isInstanceOf(InvalidAuthoringOutputException.class);
  }

  @Test
  void aCaseThatBreaksTheShapeIsRejected() throws Exception {
    String input = input(1);
    for (String bad : List.of("{\"transcript\":\"x\"}", "{\"transcript\":[1]}",
        GOOD.replace(",\"claridad\":\"confuso\"", ""),
        GOOD.replace("\"claridad\":\"confuso\"", "\"claridad\":3"),
        GOOD.replace("\"score_justifications\":{", "\"score_justifications\":[{").replace("confuso\"}", "confuso\"}]"),
        "{\"transcript\":[{\"role\":\"STUDENT\",\"content\":\"a\"},{\"role\":\"TUTOR\",\"content\":\"b\"}]}")) {
      reply(bad);
      assertThatThrownBy(() -> task.run(input, SEED)).as(bad).isInstanceOf(InvalidAuthoringOutputException.class);
    }
  }

  @Test
  void theDefaultRunUsesARandomSeedAndStillProposesTheRequestedCount() throws Exception {
    reply(GOOD);

    var result = mapper.readValue(task.run(input(3)), GoldenSetProposalResult.class);

    assertThat(result.cases()).hasSize(3);
    assertThat(result.cases()).allSatisfy(c -> assertThat(c.referenceSource())
        .isEqualTo(ProposedGoldenCase.TARGET_SOURCE));
  }

  @Test
  void aCaseWhoseRehearsalFallsOutsideToleranceIsRegeneratedAndTheClosestAttemptWins() throws Exception {
    var target = TargetScorePlan.plan(KEYS, 1, SEED).get(0);
    when(model.ask(anyString(), anyString())).thenReturn(new ModelInvocationResult(variant("primero"), "f", "m1"),
        new ModelInvocationResult(variant("segundo"), "f", "m2"), new ModelInvocationResult(variant("tercero"), "f", "m3"));
    when(scorer.score(anyList(), anyString(), anyList(), anyString()))
        .thenReturn(shifted(target, 30), shifted(target, 12), shifted(target, 40));

    var result = mapper.readValue(taskWith(2).run(input(1), SEED), GoldenSetProposalResult.class);

    var user = ArgumentCaptor.forClass(String.class);
    verify(model, times(3)).ask(contains("CASO_GOLDEN_SET_V5"), user.capture());
    assertThat(user.getAllValues().get(0)).doesNotContain("REINTENTO");
    assertThat(user.getAllValues().get(1)).contains("OBJETIVO: " + mapper.writeValueAsString(target))
        .contains("REINTENTO").contains("autonomia: quedó por").contains("en 30");
    var chosen = result.cases().get(0);
    assertThat(chosen.transcript().get(0).content()).isEqualTo("segundo");
    assertThat(chosen.rehearsalScores()).isEqualTo(shifted(target, 12));
    assertThat(chosen.generation()).isEqualTo(new ProposedGoldenCase.Generation(3, true));
    assertThat(chosen.referenceScores()).isEqualTo(target);
    assertThat(chosen.referenceSource()).isEqualTo(ProposedGoldenCase.TARGET_SOURCE);
    assertThat(result.provenance().modelId()).isEqualTo("m2");
  }

  @Test
  void theFeedbackSaysWhichDimensionsWereAboveAndWhichBelow() throws Exception {
    var target = TargetScorePlan.plan(KEYS, 1, SEED).get(0);
    Map<String, Integer> mixed = new LinkedHashMap<>(target);
    mixed.put("autonomia", Math.min(100, target.get("autonomia") + 30));
    mixed.put("claridad", Math.max(0, target.get("claridad") - 30));
    reply(GOOD);
    when(scorer.score(anyList(), anyString(), anyList(), anyString())).thenReturn(mixed, target);

    taskWith(1).run(input(1), SEED);

    var user = ArgumentCaptor.forClass(String.class);
    verify(model, times(2)).ask(anyString(), user.capture());
    assertThat(user.getAllValues().get(1)).contains("autonomia: quedó por encima en")
        .contains("claridad: quedó por debajo en");
  }

  @Test
  void aCaseBackInsideToleranceStopsRegeneratingAndRecordsItsAttempts() throws Exception {
    var target = TargetScorePlan.plan(KEYS, 1, SEED).get(0);
    reply(GOOD);
    when(scorer.score(anyList(), anyString(), anyList(), anyString())).thenReturn(shifted(target, 30), shifted(target, 5));

    var result = mapper.readValue(taskWith(5).run(input(1), SEED), GoldenSetProposalResult.class);

    verify(model, times(2)).ask(anyString(), anyString());
    assertThat(result.cases().get(0).generation()).isEqualTo(new ProposedGoldenCase.Generation(2, false));
  }

  @Test
  void aCaseInsideToleranceIsGeneratedOnce() throws Exception {
    var target = TargetScorePlan.plan(KEYS, 1, SEED).get(0);
    reply(GOOD);
    when(scorer.score(anyList(), anyString(), anyList(), anyString())).thenReturn(shifted(target, 10));

    var result = mapper.readValue(taskWith(2).run(input(1), SEED), GoldenSetProposalResult.class);

    verify(model, times(1)).ask(anyString(), anyString());
    assertThat(result.cases().get(0).generation()).isEqualTo(new ProposedGoldenCase.Generation(1, false));
  }

  @Test
  void zeroRegenerationsKeepsTheSingleCallBehaviourEvenWhenTheRehearsalIsFar() throws Exception {
    var target = TargetScorePlan.plan(KEYS, 2, SEED).get(0);
    reply(GOOD);
    when(scorer.score(anyList(), anyString(), anyList(), anyString())).thenReturn(shifted(target, 40));

    var result = mapper.readValue(taskWith(0).run(input(2), SEED), GoldenSetProposalResult.class);

    verify(model, times(2)).ask(anyString(), anyString());
    assertThat(result.cases()).allSatisfy(c -> assertThat(c.generation().attempts()).isEqualTo(1));
    assertThat(result.cases().get(0).generation().outsideTolerance()).isTrue();
  }

  @Test
  void theRegenerationCapIsRespected() throws Exception {
    var target = TargetScorePlan.plan(KEYS, 1, SEED).get(0);
    reply(GOOD);
    when(scorer.score(anyList(), anyString(), anyList(), anyString())).thenReturn(shifted(target, 40));

    var result = mapper.readValue(taskWith(3).run(input(1), SEED), GoldenSetProposalResult.class);

    verify(model, times(4)).ask(anyString(), anyString());
    assertThat(result.cases().get(0).generation()).isEqualTo(new ProposedGoldenCase.Generation(4, true));
  }

  @Test
  void aRegenerationThatBreaksTheShapeKeepsTheCaseAlreadyGenerated() throws Exception {
    var target = TargetScorePlan.plan(KEYS, 1, SEED).get(0);
    when(model.ask(anyString(), anyString())).thenReturn(new ModelInvocationResult(variant("valido"), "f", "m"),
        new ModelInvocationResult("{\"transcript\":\"x\"}", "f", "m"));
    when(scorer.score(anyList(), anyString(), anyList(), anyString())).thenReturn(shifted(target, 30));

    var result = mapper.readValue(taskWith(1).run(input(1), SEED), GoldenSetProposalResult.class);

    assertThat(result.cases().get(0).transcript().get(0).content()).isEqualTo("valido");
    assertThat(result.cases().get(0).generation()).isEqualTo(new ProposedGoldenCase.Generation(2, true));
  }

  @Test
  void aCaseWithoutRehearsalSignalIsNotRegenerated() throws Exception {
    reply(GOOD);
    when(scorer.score(anyList(), anyString(), anyList(), anyString())).thenReturn(Map.of());

    var result = mapper.readValue(taskWith(2).run(input(1), SEED), GoldenSetProposalResult.class);

    verify(model, times(1)).ask(anyString(), anyString());
    assertThat(result.cases().get(0).generation()).isEqualTo(new ProposedGoldenCase.Generation(1, false));
  }

  @Test
  void aWorseRegenerationNeverReplacesTheBetterAttempt() throws Exception {
    var target = TargetScorePlan.plan(KEYS, 1, SEED).get(0);
    when(model.ask(anyString(), anyString())).thenReturn(new ModelInvocationResult(variant("mejor"), "f", "m"),
        new ModelInvocationResult(variant("peor"), "f", "m"));
    when(scorer.score(anyList(), anyString(), anyList(), anyString())).thenReturn(shifted(target, 15), shifted(target, 40));

    var result = mapper.readValue(taskWith(1).run(input(1), SEED), GoldenSetProposalResult.class);

    assertThat(result.cases().get(0).transcript().get(0).content()).isEqualTo("mejor");
  }

  private GoldenSetProposalTask taskWith(int regenerations, int rehearsals, TargetMode mode) {
    return new GoldenSetProposalTask(model, scorer, mapper,
        new GoldenSetProposalProperties(regenerations, rehearsals, mode),
        new CalibrationVerdictProperties(BigDecimal.valueOf(5), 10, 20));
  }

  @Test
  void inLevelsModeTheTargetsAreTheTeachersAnchorScoresAndTheCaseIsWrittenWithTheV6Template() throws Exception {
    reply(GOOD);
    // Las anclas de las dimensiones del pedido son 20, 55 y 90 (AuthoringFixtures.dimension), no 25, 60 y 90.
    List<Map<String, Integer>> targets = TargetScorePlan.planLevels(KEYS, 4, SEED,
        Map.of("autonomia", List.of(20, 55, 90), "claridad", List.of(20, 55, 90)));

    var result = mapper.readValue(taskWith(0, 1, TargetMode.LEVELS).run(input(4), SEED),
        GoldenSetProposalResult.class);

    for (int i = 0; i < 4; i++) {
      var proposed = result.cases().get(i);
      assertThat(proposed.referenceScores()).isEqualTo(targets.get(i));
      assertThat(proposed.referenceScores().values()).allSatisfy(score -> assertThat(score).isIn(20, 55, 90));
      assertThat(proposed.referenceSource()).isEqualTo(ProposedGoldenCase.TARGET_SOURCE);
    }
    assertThat(result.provenance().generatorVersion()).isEqualTo("golden-case-v6");
    var user = ArgumentCaptor.forClass(String.class);
    verify(model, times(4)).ask(contains("TAREA: CASO_GOLDEN_SET_V6"), user.capture());
    assertThat(user.getAllValues()).allSatisfy(text -> assertThat(text).contains("NIVELES: ")
        .contains("<nivel_pedido>").doesNotContain("OBJETIVO:"));
  }

  @Test
  void withSeveralRehearsalsTheStoredRehearsalIsTheMedianAndTheVersionStaysV5() throws Exception {
    when(model.ask(anyString(), anyString())).thenReturn(new ModelInvocationResult(GOOD, "fake", "fake-model"));
    when(scorer.score(anyList(), anyString(), anyList(), anyString())).thenReturn(
        Map.of("autonomia", 10, "claridad", 40), Map.of("autonomia", 20, "claridad", 35),
        Map.of("autonomia", 90, "claridad", 30), Map.of("autonomia", 10, "claridad", 40),
        Map.of("autonomia", 20, "claridad", 35), Map.of("autonomia", 90, "claridad", 30));

    var result = mapper.readValue(taskWith(0, 3, TargetMode.EXACT).run(input(2), SEED),
        GoldenSetProposalResult.class);

    verify(scorer, times(6)).score(anyList(), eq("Sumá una lista"), anyList(), eq("Mirá la autonomía"));
    assertThat(result.cases()).allSatisfy(proposed ->
        assertThat(proposed.rehearsalScores()).isEqualTo(Map.of("autonomia", 20, "claridad", 35)));
    assertThat(result.provenance().generatorVersion()).isEqualTo("golden-case-v5");
  }
}
