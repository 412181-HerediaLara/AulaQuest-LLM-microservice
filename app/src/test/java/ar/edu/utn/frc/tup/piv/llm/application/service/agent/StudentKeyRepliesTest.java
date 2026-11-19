package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ProviderUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import org.junit.jupiter.api.Test;

/** Solo lo que es de la credencial del alumno da 424: rechazada, limitada o
 * sin saldo. Una caída del proveedor, un plazo vencido o un error nuestro no
 * se le atribuyen a su key. */
class StudentKeyRepliesTest {

  private static ProviderException provider(ProviderFailureCategory category, boolean economic) {
    return new ProviderException("PROVIDER_HTTP_4XX", "rechazo", null, new ProviderFailure(category, 401, economic));
  }

  @Test
  void aRejectedOrRevokedKeyIsInvalidKey() {
    assertThat(StudentKeyReplies.reasonOf(provider(ProviderFailureCategory.ACCESS_DENIED, false)))
        .contains(StudentKeyReplies.INVALID_KEY);
  }

  @Test
  void aLimitedKeyIsRateLimitedAndAnEmptyAccountIsQuotaExhaustedEvenWhenWrapped() {
    assertThat(StudentKeyReplies.reasonOf(provider(ProviderFailureCategory.CAPACITY_LIMITED, false)))
        .contains(StudentKeyReplies.RATE_LIMITED);
    assertThat(StudentKeyReplies.reasonOf(new ModelUnavailableException("agotó reintentos",
        provider(ProviderFailureCategory.CAPACITY_LIMITED, true)))).contains(StudentKeyReplies.QUOTA_EXHAUSTED);
  }

  @Test
  void anOutageATimeoutOrARetiredModelIsNotBlamedOnTheKey() {
    assertThat(StudentKeyReplies.reasonOf(provider(ProviderFailureCategory.PROVIDER_FAILURE, false))).isEmpty();
    assertThat(StudentKeyReplies.reasonOf(provider(ProviderFailureCategory.TRANSPORT_FAILURE, false))).isEmpty();
    assertThat(StudentKeyReplies.reasonOf(provider(ProviderFailureCategory.RESOURCE_NOT_FOUND, false))).isEmpty();
    assertThat(StudentKeyReplies.reasonOf(provider(ProviderFailureCategory.TIMEOUT, false))).isEmpty();
    assertThat(StudentKeyReplies.reasonOf(new ModelTimeoutException("lento"))).isEmpty();
    assertThat(StudentKeyReplies.reasonOf(new ModelUnavailableException("el modelo del curso ya no existe"))).isEmpty();
    assertThat(StudentKeyReplies.reasonOf(new ProviderUnavailableException("breaker"))).isEmpty();
  }

  @Test
  void ourOwnErrorsAreNotBlamedOnTheStudentKey() {
    assertThat(StudentKeyReplies.reasonOf(provider(ProviderFailureCategory.INVALID_CONFIGURATION, false))).isEmpty();
    assertThat(StudentKeyReplies.reasonOf(provider(ProviderFailureCategory.INVALID_REQUEST, false))).isEmpty();
    assertThat(StudentKeyReplies.reasonOf(new IllegalStateException("bug"))).isEmpty();
  }
}
