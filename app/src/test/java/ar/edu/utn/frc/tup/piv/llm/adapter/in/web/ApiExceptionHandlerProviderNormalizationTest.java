package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

/** La API conserva su contrato y no publica causas o metadata del SDK. */
class ApiExceptionHandlerProviderNormalizationTest {
  @Test
  void normalizedFailureDoesNotExposeTechnicalCauseOrChangePublicProblemContract() throws Exception {
    var request = new MockHttpServletRequest();
    request.addHeader("X-Request-Id", "normalization-test");
    var cause = new RuntimeException("synthetic-body-prompt-key-private");
    var failure = new ProviderException("PROVIDER_INVOCATION_FAILED", "mensaje controlado", cause, ProviderFailure.http(401));
    var problem = new ApiExceptionHandler().providerFailure(failure, request);
    assertThat(problem.getStatus()).isEqualTo(503);
    assertThat(problem.getDetail()).isEqualTo("El proveedor de IA no está disponible en este momento.");
    assertThat(problem.getProperties()).containsEntry("provider_code", "PROVIDER_INVOCATION_FAILED");
    assertThat(new ObjectMapper().writeValueAsString(problem)).doesNotContain("synthetic-body-prompt-key-private", "ACCESS_DENIED");
  }

  /** HU 10088: con el Vault caído el problema dice que falló el almacén de claves, no el proveedor. */
  @Test
  void aVaultOutageIsAnUnavailableKeyStoreNotAnUnavailableProvider() {
    var request = new MockHttpServletRequest();
    var failure = new ProviderException("SECRET_STORE_UNAVAILABLE", "El almacén de claves no está disponible");

    var problem = new ApiExceptionHandler().providerFailure(failure, request);

    assertThat(problem.getStatus()).isEqualTo(503);
    assertThat(problem.getProperties()).containsEntry("error", "secret_store_unavailable")
        .containsEntry("provider_code", "SECRET_STORE_UNAVAILABLE");
  }

  @org.junit.jupiter.params.ParameterizedTest
  @org.junit.jupiter.params.provider.ValueSource(strings = {"PROVIDER_HTTP_429", "PROVIDER_INVOCATION_FAILED"})
  void externalCapacityIsNotPresentedAsStudentBalanceOrInvalidInput(String code) throws Exception {
    var failure = new ProviderException(code, "synthetic-secret-prompt", null, ProviderFailure.http(429));
    var problem = new ApiExceptionHandler().providerFailure(failure, new MockHttpServletRequest());
    assertThat(problem.getStatus()).isEqualTo(503);
    assertThat(problem.getProperties()).containsEntry("code", "SERVICE_UNAVAILABLE")
        .containsEntry("error", "provider_unavailable");
    assertThat(new ObjectMapper().writeValueAsString(problem))
        .doesNotContain("synthetic-secret-prompt", "ai_balance_exhausted");
  }

  @Test
  void anUnrecognizedProviderCodeCannotLeakArbitraryContent() throws Exception {
    var failure = new ProviderException("synthetic-private-provider-body", "synthetic-secret-prompt");
    var problem = new ApiExceptionHandler().providerFailure(failure, new MockHttpServletRequest());
    assertThat(problem.getProperties()).containsEntry("provider_code", "PROVIDER_FAILURE");
    assertThat(new ObjectMapper().writeValueAsString(problem)).doesNotContain("synthetic-private", "synthetic-secret");
  }
}
