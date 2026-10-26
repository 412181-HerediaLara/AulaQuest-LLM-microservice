package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.TruncatedModelResponseException;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.ModelRun;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** El gateway no acepta un JSON del evaluador que el proveedor cortó por el
 * tope de salida, y no pierde el motivo de fin al normalizar el texto. */
class ModelInvocationServiceTruncationTest {
  private static final String VALID =
      "{\"autonomy\":80,\"justification\":{\"autonomy\":\"Justificación de autonomy\"},\"confidence\":0.8}";

  private static ModelInvocationService service(ModelInvocationResult reply) {
    return service(ModelFunction.EVALUATOR, reply);
  }

  private static ModelInvocationService service(ModelFunction function, ModelInvocationResult reply) {
    var configs = mock(FunctionModelConfigRepository.class);
    when(configs.findConfiguration(function))
        .thenReturn(Optional.of(new FunctionModelConfiguration(UUID.randomUUID(), true)));
    var deployments = mock(ModelDeploymentRepository.class);
    when(deployments.byId(any())).thenReturn(Optional.of(
        new ModelDeploymentSummary(UUID.randomUUID(), "gemini", "gemini-3.5-flash-lite", "1.0", "ENABLED")));
    return ModelInvocationServiceTestFactory.create(configs, deployments, new ModelInvocationPort() {
      @Override
      public ModelInvocationResult invoke(ResolvedModelInvocation request) {
        return reply;
      }

      @Override
      public String provider() {
        return "gemini";
      }

      @Override
      public String model() {
        return "gemini-3.5-flash-lite";
      }
    });
  }

  private static ModelInvocationResult reply(String text, ModelRun.FinishReason finish) {
    return new ModelInvocationResult(text, "gemini", "gemini-3.5-flash-lite", 10, 20)
        .withCompletion(new ModelInvocationResult.Completion(finish, 12));
  }

  private static ModelInvocationResult invoke(ModelInvocationResult reply) {
    return service(reply).invoke(ModelFunction.EVALUATOR, "system", "user", Duration.ofSeconds(2),
        List.of("autonomy"));
  }

  @Test
  void aTruncatedEvaluatorReplyIsRejectedEvenIfItsJsonCloses() {
    assertThatThrownBy(() -> invoke(reply(VALID, ModelRun.FinishReason.LENGTH)))
        .isInstanceOf(TruncatedModelResponseException.class)
        .hasMessageContaining("truncada");
  }

  @Test
  void normalizingTheTextKeepsTheFinishReason() {
    assertThatThrownBy(() -> invoke(reply("```json\n" + VALID + "\n```", ModelRun.FinishReason.LENGTH)))
        .isInstanceOf(TruncatedModelResponseException.class);

    var done = invoke(reply("```json\n" + VALID + "\n```", ModelRun.FinishReason.STOP));

    assertThat(done.text()).isEqualTo(VALID);
    assertThat(done.completion().finish()).isEqualTo(ModelRun.FinishReason.STOP);
    assertThat(done.completion().reasoningTokens()).isEqualTo(12);
  }

  // Gemini devuelve vacío con LENGTH cuando el razonamiento se gasta todo el tope. Fuera del
  // evaluador no hay JSON que truncar: lo rechaza la validación de prosa como respuesta vacía.
  @Test
  void anEmptyCutReplyOutsideTheEvaluatorIsRejectedAsEmpty() {
    var service = service(ModelFunction.TUTOR, reply("", ModelRun.FinishReason.LENGTH));

    Throwable error = org.assertj.core.api.Assertions.catchThrowable(
        () -> service.invoke(ModelFunction.TUTOR, "system", "user", Duration.ofSeconds(2)));

    Throwable invalid = error;
    while (invalid != null && !(invalid instanceof InvalidModelResponseException)) {
      invalid = invalid.getCause();
    }
    assertThat(invalid).isNotNull().isNotInstanceOf(TruncatedModelResponseException.class)
        .hasMessageContaining("vacía");
  }
}
