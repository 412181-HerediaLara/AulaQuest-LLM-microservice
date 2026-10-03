package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelResponseSchema;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Los 3 escenarios BDD de `LLM-S01-H10`. */
class FakeModelAdapterTest {

  @Test
  void respondsWithSimulatedDataThroughThePort() {
    var adapter = new FakeModelAdapter(Duration.ZERO, false);
    var request =
        new ModelInvocationRequest(
            ModelFunction.TUTOR, "system", "¿Cómo ordeno una lista?", Duration.ofSeconds(1));

    var result = adapter.invoke(invocation(request, "fake-socratic-v1"));

    assertThat(result.text()).isNotBlank();
    assertThat(result.provider()).isEqualTo("fake");
    assertThat(result.model()).isEqualTo("fake-socratic-v1");
  }

  @Test
  void reportsTheEvaluatorModelWhenItSimulatesTheEvaluator() {
    var adapter = new FakeModelAdapter(Duration.ZERO, false);
    var request =
        new ModelInvocationRequest(
            ModelFunction.EVALUATOR, "system", "transcripción", Duration.ofSeconds(1));

    assertThat(adapter.invoke(invocation(request, "fake-evaluator-v1")).model())
        .isEqualTo("fake-evaluator-v1");
  }

  @Test
  void canBeForcedToReturnAnOutOfSchemaResponse() {
    var adapter = new FakeModelAdapter(Duration.ZERO, true);
    var request =
        new ModelInvocationRequest(
            ModelFunction.TUTOR, "system", "pregunta", Duration.ofSeconds(1));

    var result = adapter.invoke(invocation(request, "fake-socratic-v1"));

    assertThat(result.text()).isBlank();
  }

  @Test
  void respondsWithAValidDeterministicScoreJsonForTheEvaluator() {
    var adapter = new FakeModelAdapter(Duration.ZERO, false);
    var request =
        new ModelInvocationRequest(
            ModelFunction.EVALUATOR, "system", "transcripción de prueba", Duration.ofSeconds(1));

    var first = adapter.invoke(invocation(request, "fake-evaluator-v1"));
    var second = adapter.invoke(invocation(request, "fake-evaluator-v1"));

    new ModelResponseSchema().validate(ModelFunction.EVALUATOR, first.text());
    assertThat(first.text()).isEqualTo(second.text());
  }

  @Test
  void canSimulateADelayLongerThanTheCallersTimeout() {
    var adapter = new FakeModelAdapter(Duration.ofMillis(200), false);
    var request =
        new ModelInvocationRequest(
            ModelFunction.TUTOR, "system", "pregunta", Duration.ofMillis(50));

    long start = System.currentTimeMillis();
    adapter.invoke(invocation(request, "fake-socratic-v1"));
    long elapsed = System.currentTimeMillis() - start;

    assertThat(elapsed).isGreaterThanOrEqualTo(200);
  }

  private ResolvedModelInvocation invocation(ModelInvocationRequest request, String modelId) {
    return new ResolvedModelInvocation(
        request, new ModelDeploymentSummary(UUID.randomUUID(), "fake", modelId, "1", "ENABLED"));
  }
  @Test
  void respondsWithEvaluatorDimensionsExtractedFromSystemPrompt() {
    var adapter = new FakeModelAdapter(Duration.ZERO, false);
    var request =
        new ModelInvocationRequest(
            ModelFunction.EVALUATOR, "- performance (peso 50.00):\n- security (peso 50.00):\n", "transcripcion", Duration.ofSeconds(1));

    var result = adapter.invoke(invocation(request, "fake-evaluator-v1"));

    assertThat(result.text()).contains("\"performance\":").contains("\"security\":");
  }

}


