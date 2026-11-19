package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import ar.edu.utn.frc.tup.piv.llm.application.CalibrationInferencePolicy;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationCredential;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationModelCapabilities;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunExecution.CalibrationCase;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationEffectProperties;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationRepetitionProperties;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationTimingProperties;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.StagedScoringProperties;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationEffectPort;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CalibrationEffectMeasurerTest {
  private static final ObjectMapper JSON = new ObjectMapper();

  private final UUID runId = UUID.randomUUID();
  private final UUID courseId = UUID.randomUUID();
  private final UUID deployment = UUID.randomUUID();
  private final Map<String, CalibrationEffectPort.Baseline> stored = new LinkedHashMap<>();
  private final CalibrationEffectPort port = new CalibrationEffectPort() {
    @Override
    public Map<String, Baseline> findBaselines(UUID run, Collection<String> hashes) {
      Map<String, Baseline> found = new LinkedHashMap<>();
      hashes.stream().filter(stored::containsKey).forEach(hash -> found.put(hash, stored.get(hash)));
      return found;
    }

    @Override
    public void saveBaseline(UUID run, String hash, Baseline baseline) {
      stored.put(hash, baseline);
    }

    @Override
    public void recordEffect(UUID run, ar.edu.utn.frc.tup.piv.llm.domain.CalibrationEffect.Result effect) {
      // No hace falta en estas pruebas.
    }
  };

  private static CalibrationModelCapabilities capabilities() {
    return new CalibrationModelCapabilities(new CalibrationModelCapabilities.Inference(true, true, true, false),
        new CalibrationModelCapabilities.Features(false, false, true, true));
  }

  private static CalibrationCase caseOf(String text) {
    Map<Dimension, Integer> scores = new EnumMap<>(Dimension.class);
    for (Dimension dimension : Dimension.values()) {
      scores.put(dimension, 60);
    }
    return new CalibrationCase(UUID.randomUUID(),
        JSON.createArrayNode().add(JSON.createObjectNode().put("content", text)),
        JSON.createObjectNode().put("topic", "colas"), scores, Map.of());
  }

  private CalibrationRunExecution execution(String stage, UUID course, String rubric, long seed,
      List<CalibrationCase> cases) {
    Map<Dimension, Integer> weights = new EnumMap<>(Dimension.class);
    for (Dimension dimension : Dimension.values()) {
      weights.put(dimension, 20);
    }
    return new CalibrationRunExecution(
        new CalibrationRunExecution.RunContext(new CalibrationRunExecution.CalibrationRun(runId, course, stage),
            new CalibrationRunExecution.CalibrationDeployment(deployment, UUID.randomUUID(), "openai-compatible",
                "deepseek")),
        new CalibrationRunExecution.Content(rubric, null, "instrucciones", List.of(), cases),
        new CalibrationRunExecution.Scoring(weights, Map.of(), Map.of("AUTONOMY", List.of(25, 60, 90))),
        new CalibrationRunExecution.Inference(seed));
  }

  private static CalibrationInferencePolicy.EffectiveSettings settings(long seed) {
    var repetitions = new CalibrationRepetitionProperties(5, 15, 1, 4096, 1);
    return new CalibrationInferencePolicy(repetitions, CalibrationTimingProperties.defaults(),
        new StagedScoringProperties(2, 5, 10, 20)).resolve(capabilities(), seed);
  }

  private CalibrationTeam.Member member(String model) {
    return new CalibrationTeam.Member(UUID.randomUUID(), mock(CalibrationCredential.class), "openai-compatible",
        model, "v1", capabilities());
  }

  private CalibrationEffectMeasurer measurer(boolean enabled) {
    return new CalibrationEffectMeasurer(port, new CalibrationEffectProperties(enabled, BigDecimal.valueOf(0.5)), JSON);
  }

  @Test
  void theHashDependsOnTheInputButNotOnTheSampleSeedNorTheTeacherPackage() {
    var measurer = measurer(true);
    var item = caseOf("hola");
    var base = measurer.inputHash(execution("COURSE", courseId, "R", 7L, List.of(item)), settings(7L),
        CalibrationTeam.NONE, item);

    assertThat(base).hasSize(64).matches("[0-9a-f]+");
    var otherSeed = measurer.inputHash(execution("COURSE", courseId, "R", 99L, List.of(item)), settings(99L),
        CalibrationTeam.NONE, item);
    assertThat(otherSeed).isEqualTo(base);
    // Las instrucciones docentes no entran: solo cuenta lo que ve la corrida sin paquete.
    var other = execution("COURSE", courseId, "R", 7L, List.of(item));
    var withOtherInstructions = new CalibrationRunExecution(other.run(),
        new CalibrationRunExecution.Content("R", null, "otras instrucciones", List.of(), List.of(item)),
        other.scoring(), other.inference());
    assertThat(measurer.inputHash(withOtherInstructions, settings(7L), CalibrationTeam.NONE, item)).isEqualTo(base);

    assertThat(measurer.inputHash(execution("COURSE", courseId, "R2", 7L, List.of(item)), settings(7L),
        CalibrationTeam.NONE, item)).isNotEqualTo(base);
    assertThat(measurer.inputHash(other, settings(7L), CalibrationTeam.NONE, caseOf("chau"))).isNotEqualTo(base);
    var team = new CalibrationTeam(member("luna"), member("qwen"));
    assertThat(measurer.inputHash(other, settings(7L), team, item)).isNotEqualTo(base);
    var otherTeam = new CalibrationTeam(member("luna"), member("qwen"));
    assertThat(measurer.inputHash(other, settings(7L), otherTeam, item))
        .isNotEqualTo(measurer.inputHash(other, settings(7L), team, item));
  }

  @Test
  void aPlanCountsTheCallsOnlyOfTheCasesWithoutAStoredAnswer() {
    var measurer = measurer(true);
    var first = caseOf("uno");
    var second = caseOf("dos");
    var execution = execution("COURSE", courseId, "R", 7L, List.of(first, second));
    var cold = measurer.plan(runId, execution, settings(7L), CalibrationTeam.NONE, 5);

    assertThat(cold.active()).isTrue();
    assertThat(cold.hashes()).hasSize(2);
    assertThat(cold.pendingCalls()).isEqualTo(10);
    assertThat(cold.cached()).isEmpty();

    stored.put(cold.hashes().get(0), new CalibrationEffectPort.Baseline(Map.of("AUTONOMY", 60), false));
    var warm = measurer.plan(runId, execution, settings(7L), CalibrationTeam.NONE, 5);
    assertThat(warm.pendingCalls()).isEqualTo(5);
    assertThat(warm.cached().get(warm.hashes().get(0)).scores()).containsEntry("AUTONOMY", 60);
    assertThat(warm.cached()).doesNotContainKey(warm.hashes().get(1));
  }

  @Test
  void thereIsNoPlanWhenItIsOffOrTheRunHasNoTeacherPackage() {
    var item = caseOf("uno");
    var course = execution("COURSE", courseId, "R", 7L, List.of(item));
    assertThat(measurer(false).plan(runId, course, settings(7L), CalibrationTeam.NONE, 5).active()).isFalse();
    assertThat(measurer(true).plan(runId, execution("PLATFORM", courseId, "R", 7L, List.of(item)), settings(7L),
        CalibrationTeam.NONE, 5).active()).isFalse();
    assertThat(measurer(true).plan(runId, execution("COURSE", null, "R", 7L, List.of(item)), settings(7L),
        CalibrationTeam.NONE, 5).active()).isFalse();
    assertThat(CalibrationEffectMeasurer.Plan.NONE.pendingCalls()).isZero();
  }
}
