package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ProviderUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import org.junit.jupiter.api.Test;

/** Solo lo que falla del lado del proveedor culpa a la key del alumno (424);
 * una key rechazada, limitada o sin saldo dice por qué, y un error nuestro no. */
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
  void aLimitedKeyIsRateLimitedAndAnEmptyAccountIsQuotaExhausted() {
    assertThat(StudentKeyReplies.reasonOf(provider(ProviderFailureCategory.CAPACITY_LIMITED, false)))
        .contains(StudentKeyReplies.RATE_LIMITED);
    assertThat(StudentKeyReplies.reasonOf(provider(ProviderFailureCategory.CAPACITY_LIMITED, true)))
        .contains(StudentKeyReplies.QUOTA_EXHAUSTED);
  }

  @Test
  void aProviderFailureWrappedAfterTheRetriesIsStillTheProvider() {
    var wrapped = new ModelUnavailableException("agotó reintentos",
        provider(ProviderFailureCategory.PROVIDER_FAILURE, false));

    assertThat(StudentKeyReplies.reasonOf(wrapped)).contains(StudentKeyReplies.PROVIDER_ERROR);
    assertThat(StudentKeyReplies.reasonOf(provider(ProviderFailureCategory.TIMEOUT, false)))
        .contains(StudentKeyReplies.TIMEOUT);
    assertThat(StudentKeyReplies.reasonOf(new ModelTimeoutException("lento"))).contains(StudentKeyReplies.TIMEOUT);
    assertThat(StudentKeyReplies.reasonOf(new ProviderUnavailableException("breaker")))
        .contains(StudentKeyReplies.PROVIDER_ERROR);
  }

  @Test
  void ourOwnErrorsAreNotBlamedOnTheStudentKey() {
    assertThat(StudentKeyReplies.reasonOf(provider(ProviderFailureCategory.INVALID_CONFIGURATION, false))).isEmpty();
    assertThat(StudentKeyReplies.reasonOf(provider(ProviderFailureCategory.INVALID_REQUEST, false))).isEmpty();
    assertThat(StudentKeyReplies.reasonOf(new IllegalStateException("bug"))).isEmpty();
  }
}
