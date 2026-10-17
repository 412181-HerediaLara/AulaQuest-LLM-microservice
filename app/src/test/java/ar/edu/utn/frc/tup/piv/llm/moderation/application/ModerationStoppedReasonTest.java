package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClientResponseException;

/** Por qué se detiene una corrida: con el AI Gateway el 429 llega envuelto en otras excepciones. */
class ModerationStoppedReasonTest {

  private static RestClientResponseException tooManyRequests() {
    return new RestClientResponseException("429 Too Many Requests", 429, "Too Many Requests", null, null, null);
  }

  @Test
  void aDirectTooManyRequestsIsRateLimited() {
    assertThat(ModerationResponseCompletionService.reasonOf(tooManyRequests()))
        .isEqualTo(ModerationResponseCompletionService.RATE_LIMITED);
  }

  /** Cadena que arma el gateway: IllegalStateException, Transient, ExecutionException y el error HTTP. */
  @Test
  void aTooManyRequestsWrappedByTheGatewayIsStillRateLimited() {
    Exception execution = new java.util.concurrent.ExecutionException(tooManyRequests());
    RuntimeException transientFailure = new RuntimeException(execution.getMessage(), execution);
    RuntimeException wrapped =
        new IllegalStateException("El proveedor de moderación 'llama-guard' falló", transientFailure);

    assertThat(ModerationResponseCompletionService.reasonOf(wrapped))
        .isEqualTo(ModerationResponseCompletionService.RATE_LIMITED);
  }

  @Test
  void otherFailuresAreProviderDown() {
    RuntimeException serverError = new IllegalStateException(
        "El proveedor de moderación 'llama-guard' falló",
        new RestClientResponseException("503 Service Unavailable", 503, "x", null, null, null));

    assertThat(ModerationResponseCompletionService.reasonOf(serverError))
        .isEqualTo(ModerationResponseCompletionService.PROVIDER_DOWN);
    assertThat(ModerationResponseCompletionService.reasonOf(new IllegalStateException()))
        .isEqualTo(ModerationResponseCompletionService.PROVIDER_DOWN);
  }

  /** El contrato solo tiene RATE_LIMITED y PROVIDER_DOWN: presupuesto agotado y
   * breaker abierto del gateway se informan como proveedor caído. */
  @Test
  void anExhaustedBudgetOrAnOpenBreakerIsReportedAsProviderDown() {
    RuntimeException budget = new ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException(
        ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction.SOCIAL_MODERATION_BATCH, "agotado");
    RuntimeException breaker = new IllegalStateException("x",
        new ar.edu.utn.frc.tup.piv.llm.domain.ai.ProviderUnavailableException("circuit breaker abierto"));

    assertThat(ModerationResponseCompletionService.reasonOf(budget))
        .isEqualTo(ModerationResponseCompletionService.PROVIDER_DOWN);
    assertThat(ModerationResponseCompletionService.reasonOf(breaker))
        .isEqualTo(ModerationResponseCompletionService.PROVIDER_DOWN);
  }

  @Test
  void aCauseCycleDoesNotLoopForever() {
    RuntimeException first = new RuntimeException("a");
    RuntimeException second = new RuntimeException("b", first);
    first.initCause(second);

    assertThat(ModerationResponseCompletionService.reasonOf(first))
        .isEqualTo(ModerationResponseCompletionService.PROVIDER_DOWN);
  }
}
