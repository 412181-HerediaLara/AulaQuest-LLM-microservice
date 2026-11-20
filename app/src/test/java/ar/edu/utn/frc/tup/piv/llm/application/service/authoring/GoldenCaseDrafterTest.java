package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import static ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringFixtures.dimension;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorAuthoringModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.ProposedCaseScorer;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidAuthoringOutputException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ProposedGoldenCase;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAnchor;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAnchors;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricDimensionSpec;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.TargetMode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Generador de un caso: ensayo con mediana en paralelo y objetivo por niveles (plantillas v5 y v6). */
class GoldenCaseDrafterTest {
  private static final List<String> KEYS = List.of("autonomia", "claridad");
  private static final String GOOD = "{\"transcript\":[{\"role\":\"STUDENT\",\"content\":\"no sé\"},"
      + "{\"role\":\"TUTOR\",\"content\":\"¿qué probaste?\"}],"
      + "\"score_justifications\":{\"autonomia\":\"pide todo\",\"claridad\":\"confuso\"}}";
  private static final Map<String, Integer> TARGET = Map.of("autonomia", 60, "claridad", 90);

  private final ObjectMapper mapper = new ObjectMapper();
  private final EvaluatorAuthoringModelPort model = mock(EvaluatorAuthoringModelPort.class);
  private final ProposedCaseScorer scorer = mock(ProposedCaseScorer.class);

  private GoldenCaseDrafter drafter(int regenerations, int repetitions, TargetMode mode) {
    return new GoldenCaseDrafter(model, scorer, mapper,
        new GoldenCaseDrafter.Options(regenerations, 10, 20, repetitions, mode));
  }

  private GoldenCaseDrafter.Scoring scoring() {
    return new GoldenCaseDrafter.Scoring(rubric(), "Sumá una lista", "Mirá la autonomía");
  }

  private static List<RubricDimensionSpec> rubric() {
    return List.of(withAnchors("autonomia", 60), withAnchors("claridad", 40));
  }

  // Anclas con textos propios para ver que a cada clave le llega la conducta de su nivel.
  private static RubricDimensionSpec withAnchors(String key, int weight) {
    RubricDimensionSpec base = dimension(key, weight);
    return new RubricDimensionSpec(key, base.name(), BigDecimal.valueOf(weight), base.description(),
        new RubricAnchors(new RubricAnchor("CONDUCTA-BAJA-" + key, 25, "EJEMPLO-BAJO-" + key),
            new RubricAnchor("CONDUCTA-MEDIA-" + key, 60, null),
            new RubricAnchor("CONDUCTA-ALTA-" + key, 90, "EJEMPLO-ALTO-" + key)));
  }

  private String data() {
    return GoldenCaseDrafter.data("Sumá una lista", "Mirá la autonomía", "[]", KEYS);
  }

  private void modelReplies() {
    when(model.ask(anyString(), anyString())).thenReturn(new ModelInvocationResult(GOOD, "fake", "fake-model"));
  }

  @Test
  void withOneRehearsalThePreviousBehaviourIsKeptAndTheCallIsNotParallel() {
    modelReplies();
    when(scorer.score(anyList(), anyString(), anyList(), anyString())).thenReturn(Map.of("autonomia", 62, "claridad", 88));

    var drafted = drafter(0, 1, TargetMode.EXACT).draft(data(), TARGET, KEYS, scoring());

    verify(scorer, times(1)).score(anyList(), anyString(), anyList(), anyString());
    assertThat(drafted.drafted().rehearsalScores()).isEqualTo(Map.of("autonomia", 62, "claridad", 88));
    assertThat(drafted.drafted().referenceScores()).isEqualTo(TARGET);
    assertThat(drafter(0, 1, TargetMode.EXACT).generatorVersion()).isEqualTo("golden-case-v5");
  }

  @Test
  void threeRehearsalsRunInParallelAndTheStoredRehearsalIsTheMedianPerDimension() throws Exception {
    modelReplies();
    // Las tres llamadas tienen que estar vivas a la vez para que el cerrojo se abra.
    var gate = new CountDownLatch(3);
    var turn = new AtomicInteger();
    when(scorer.score(anyList(), anyString(), anyList(), anyString())).thenAnswer(call -> {
      int mine = turn.getAndIncrement();
      gate.countDown();
      assertThat(gate.await(10, TimeUnit.SECONDS)).as("las repeticiones corren a la vez").isTrue();
      return switch (mine) {
        case 0 -> Map.of("autonomia", 20, "claridad", 95);
        case 1 -> Map.of("autonomia", 60, "claridad", 40);
        default -> Map.of("autonomia", 61, "claridad", 90);
      };
    });

    var drafted = drafter(0, 3, TargetMode.EXACT).draft(data(), TARGET, KEYS, scoring());

    verify(scorer, times(3)).score(anyList(), anyString(), anyList(), anyString());
    assertThat(drafted.drafted().rehearsalScores()).isEqualTo(Map.of("autonomia", 60, "claridad", 90));
    assertThat(drafted.drafted().referenceSource()).isEqualTo(ProposedGoldenCase.TARGET_SOURCE);
    assertThat(drafted.drafted().generation()).isEqualTo(new ProposedGoldenCase.Generation(1, false));
  }

  @Test
  void theDeviationIsMeasuredWithTheMedianSoOneWildRepetitionDoesNotForceARegeneration() {
    modelReplies();
    var turn = new AtomicInteger();
    when(scorer.score(anyList(), anyString(), anyList(), anyString())).thenAnswer(call -> turn.getAndIncrement() == 0
        ? Map.of("autonomia", 5, "claridad", 5) : Map.of("autonomia", 60, "claridad", 90));

    var drafted = drafter(2, 3, TargetMode.EXACT).draft(data(), TARGET, KEYS, scoring());

    verify(model, times(1)).ask(anyString(), anyString());
    assertThat(drafted.drafted().generation()).isEqualTo(new ProposedGoldenCase.Generation(1, false));
  }

  @Test
  void aRepetitionThatFailsDoesNotInvalidateTheOthers() {
    modelReplies();
    var turn = new AtomicInteger();
    when(scorer.score(anyList(), anyString(), anyList(), anyString())).thenAnswer(call -> {
      if (turn.getAndIncrement() == 1) {
        throw new ModelUnavailableException("timeout");
      }
      return Map.of("autonomia", 58, "claridad", 90);
    });

    var drafted = drafter(0, 3, TargetMode.EXACT).draft(data(), TARGET, KEYS, scoring());

    assertThat(drafted.drafted().rehearsalScores()).isEqualTo(Map.of("autonomia", 58, "claridad", 90));
  }

  @Test
  void anInvalidRepetitionIsAlsoDiscardedAndAnEvenCountAveragesTheTwoMiddleOnes() {
    modelReplies();
    var turn = new AtomicInteger();
    when(scorer.score(anyList(), anyString(), anyList(), anyString())).thenAnswer(call -> {
      if (turn.getAndIncrement() == 0) {
        throw new InvalidAuthoringOutputException("mal formada");
      }
      return turn.get() == 2 ? Map.of("autonomia", 50, "claridad", 80) : Map.of("autonomia", 61, "claridad", 91);
    });

    var drafted = drafter(0, 3, TargetMode.EXACT).draft(data(), TARGET, KEYS, scoring());

    // Dos válidas: la mediana de un par es el promedio (55,5 redondea a 56).
    assertThat(drafted.drafted().rehearsalScores().get("autonomia")).isBetween(55, 56);
  }

  @Test
  void withLessThanHalfValidTheRehearsalFailsLikeASingleRehearsalWouldAndTheCaseIsNotKept() {
    modelReplies();
    var turn = new AtomicInteger();
    when(scorer.score(anyList(), anyString(), anyList(), anyString())).thenAnswer(call -> {
      if (turn.getAndIncrement() < 2) {
        throw new ModelUnavailableException("sin cupo");
      }
      return Map.of("autonomia", 60, "claridad", 90);
    });

    assertThatThrownBy(() -> drafter(2, 3, TargetMode.EXACT).draft(data(), TARGET, KEYS, scoring()))
        .isInstanceOf(ModelUnavailableException.class);
  }

  @Test
  void withTwoRehearsalsOneValidIsEnoughAndNoneValidFails() {
    modelReplies();
    var turn = new AtomicInteger();
    when(scorer.score(anyList(), anyString(), anyList(), anyString())).thenAnswer(call -> {
      if (turn.getAndIncrement() == 0) {
        throw new IllegalStateException("cayó");
      }
      return Map.of("autonomia", 60, "claridad", 90);
    });
    var twoReps = drafter(0, 2, TargetMode.EXACT);

    assertThat(twoReps.draft(data(), TARGET, KEYS, scoring()).drafted().rehearsalScores())
        .isEqualTo(Map.of("autonomia", 60, "claridad", 90));

    when(scorer.score(anyList(), anyString(), anyList(), anyString())).thenThrow(new IllegalStateException("cayó"));
    assertThatThrownBy(() -> twoReps.draft(data(), TARGET, KEYS, scoring())).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void aRepetitionThatFailsWithACheckedCauseIsWrappedWhenNotEnoughAreValid() {
    modelReplies();
    when(scorer.score(anyList(), anyString(), anyList(), anyString())).thenAnswer(call -> {
      throw new java.io.IOException("red");
    });

    assertThatThrownBy(() -> drafter(0, 3, TargetMode.EXACT).draft(data(), TARGET, KEYS, scoring()))
        .isInstanceOf(IllegalStateException.class).hasMessageContaining("repetición del ensayo");
  }

  @Test
  void aSingleRehearsalThatFailsFailsTheAttemptAsBefore() {
    modelReplies();
    when(scorer.score(anyList(), anyString(), anyList(), anyString()))
        .thenThrow(new ModelUnavailableException("sin cupo"));

    assertThatThrownBy(() -> drafter(0, 1, TargetMode.EXACT).draft(data(), TARGET, KEYS, scoring()))
        .isInstanceOf(ModelUnavailableException.class);
  }

  @Test
  void levelsModePicksTheLevelAnchorScoresAndTheV6TemplateWithOnlyThatLevelsBehaviour() {
    modelReplies();
    when(scorer.score(anyList(), anyString(), anyList(), anyString())).thenReturn(Map.of("autonomia", 28, "claridad", 85));

    // 33 es nivel bajo, 80 es alto (ancla más cercana): el objetivo guardado es la nota del ancla (25 y 90).
    var drafted = drafter(0, 1, TargetMode.LEVELS).draft(data(), Map.of("autonomia", 33, "claridad", 80), KEYS, scoring());

    var system = ArgumentCaptor.forClass(String.class);
    var user = ArgumentCaptor.forClass(String.class);
    verify(model).ask(system.capture(), user.capture());
    assertThat(system.getValue()).startsWith("TAREA: CASO_GOLDEN_SET_V6").contains("nivel_pedido");
    assertThat(user.getValue())
        .contains("NIVELES: {\"autonomia\":\"LOW\",\"claridad\":\"HIGH\"}")
        .contains("CONDUCTA-BAJA-autonomia").contains("EJEMPLO-BAJO-autonomia")
        .contains("CONDUCTA-ALTA-claridad").contains("EJEMPLO-ALTO-claridad")
        .doesNotContain("CONDUCTA-MEDIA").doesNotContain("CONDUCTA-ALTA-autonomia")
        .doesNotContain("CONDUCTA-BAJA-claridad").doesNotContain("OBJETIVO:");
    assertThat(drafted.drafted().referenceScores()).isEqualTo(Map.of("autonomia", 25, "claridad", 90));
    assertThat(drafted.drafted().referenceSource()).isEqualTo(ProposedGoldenCase.TARGET_SOURCE);
    assertThat(drafter(0, 1, TargetMode.LEVELS).generatorVersion()).isEqualTo("golden-case-v6");
  }

  // Anclas propias del docente (20/60/90 en la primera dimensión, 10/50/95 en la segunda).
  private static List<RubricDimensionSpec> rubricWithOwnAnchors() {
    return List.of(withScores("autonomia", 60, 20, 60, 90), withScores("claridad", 40, 10, 50, 95));
  }

  private static RubricDimensionSpec withScores(String key, int weight, int low, int medium, int high) {
    RubricDimensionSpec base = withAnchors(key, weight);
    return new RubricDimensionSpec(key, base.name(), base.weight(), base.description(),
        new RubricAnchors(new RubricAnchor("CONDUCTA-BAJA-" + key, low, null),
            new RubricAnchor("CONDUCTA-MEDIA-" + key, medium, null),
            new RubricAnchor("CONDUCTA-ALTA-" + key, high, null)));
  }

  @Test
  void levelsModeUsesTheTeachersAnchorsOfEachDimensionNotTheFixedCuts() {
    modelReplies();
    when(scorer.score(anyList(), anyString(), anyList(), anyString())).thenReturn(Map.of("autonomia", 20, "claridad", 50));
    var scoring = new GoldenCaseDrafter.Scoring(rubricWithOwnAnchors(), "Sumá una lista", "Mirá la autonomía");

    // Con anclas 20/60/90 un 40 es bajo (antes, con cortes fijos, era medio) y con 10/50/95 un 72 es medio.
    var drafted = drafter(0, 1, TargetMode.LEVELS).draft(data(), Map.of("autonomia", 40, "claridad", 72), KEYS, scoring);

    var user = ArgumentCaptor.forClass(String.class);
    verify(model).ask(anyString(), user.capture());
    assertThat(user.getValue()).contains("NIVELES: {\"autonomia\":\"LOW\",\"claridad\":\"MEDIUM\"}")
        .contains("CONDUCTA-BAJA-autonomia").contains("CONDUCTA-MEDIA-claridad");
    assertThat(drafted.drafted().referenceScores()).isEqualTo(Map.of("autonomia", 20, "claridad", 50));
  }

  @Test
  void levelsModeAnchorsMediumToSixtyAndKeepsTheExistingToleranceAndRegeneration() {
    when(model.ask(anyString(), anyString())).thenReturn(new ModelInvocationResult(GOOD, "f", "m1"),
        new ModelInvocationResult(GOOD.replace("no sé", "segundo"), "f", "m2"));
    when(scorer.score(anyList(), anyString(), anyList(), anyString()))
        .thenReturn(Map.of("autonomia", 90, "claridad", 90), Map.of("autonomia", 62, "claridad", 58));

    var drafted = drafter(1, 1, TargetMode.LEVELS).draft(data(), Map.of("autonomia", 45, "claridad", 70), KEYS, scoring());

    var user = ArgumentCaptor.forClass(String.class);
    verify(model, times(2)).ask(anyString(), user.capture());
    assertThat(user.getAllValues().get(0)).contains("CONDUCTA-MEDIA-autonomia").contains("CONDUCTA-MEDIA-claridad");
    assertThat(user.getAllValues().get(1)).contains("REINTENTO").contains("NIVEL pedido")
        .contains("autonomia: quedó por encima en 30");
    assertThat(drafted.drafted().referenceScores()).isEqualTo(Map.of("autonomia", 60, "claridad", 60));
    assertThat(drafted.drafted().generation()).isEqualTo(new ProposedGoldenCase.Generation(2, false));
  }

  @Test
  void levelsModeRejectsATargetKeyThatTheRubricDoesNotHave() {
    modelReplies();

    assertThatThrownBy(() -> drafter(0, 1, TargetMode.LEVELS)
        .draft(data(), Map.of("autonomia", 60, "otra", 60), KEYS, scoring()))
        .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("otra");
  }
}
