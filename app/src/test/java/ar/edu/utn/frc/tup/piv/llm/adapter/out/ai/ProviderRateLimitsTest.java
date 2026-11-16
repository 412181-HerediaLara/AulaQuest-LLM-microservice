package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import org.junit.jupiter.api.Test;

class ProviderRateLimitsTest {

  @Test
  void nullExceptionIsNotRateLimited() {
    assertThat(ProviderRateLimits.isRateLimited(null)).isFalse();
  }

  @Test
  void defaultExceptionIsNotRateLimited() {
    var failure = new ProviderException("error", "message");
    assertThat(ProviderRateLimits.isRateLimited(failure)).isFalse();
  }

  @Test
  void http429IsRateLimited() {
    var failure = new ProviderException("error", "message", null, ProviderFailure.http(429));
    assertThat(ProviderRateLimits.isRateLimited(failure)).isTrue();
  }

  @Test
  void http503IsRateLimited() {
    var failure = new ProviderException("error", "message", null, ProviderFailure.http(503));
    assertThat(ProviderRateLimits.isRateLimited(failure)).isTrue();
  }

  @Test
  void capacityLimitedCategoryIsRateLimited() {
    var failure = new ProviderException("error", "message", null, ProviderFailure.of(ProviderFailureCategory.CAPACITY_LIMITED));
    assertThat(ProviderRateLimits.isRateLimited(failure)).isTrue();
  }

  @Test
  void otherHttpOrCategoryIsNotRateLimited() {
    var failure = new ProviderException("error", "message", null, ProviderFailure.http(500));
    assertThat(ProviderRateLimits.isRateLimited(failure)).isFalse();

    var failure2 = new ProviderException("error", "message", null, ProviderFailure.of(ProviderFailureCategory.INVALID_CONFIGURATION));
    assertThat(ProviderRateLimits.isRateLimited(failure2)).isFalse();
  }

  @Test
  void nullExceptionIsNotTransient() {
    assertThat(ProviderRateLimits.isTransient(null)).isFalse();
  }

  @Test
  void rateLimitAndServerErrorStatusesAreTransient() {
    for (int status : new int[] {429, 500, 502, 503, 504, 599}) {
      var failure = new ProviderException("error", "message", null, ProviderFailure.http(status));
      assertThat(ProviderRateLimits.isTransient(failure)).as("HTTP %d", status).isTrue();
    }
  }

  @Test
  void transientCategoriesAreTransient() {
    for (var category : new ProviderFailureCategory[] {ProviderFailureCategory.CAPACITY_LIMITED,
        ProviderFailureCategory.TIMEOUT, ProviderFailureCategory.TRANSPORT_FAILURE,
        ProviderFailureCategory.PROVIDER_FAILURE}) {
      var failure = new ProviderException("error", "message", null, ProviderFailure.of(category));
      assertThat(ProviderRateLimits.isTransient(failure)).as(category.name()).isTrue();
    }
  }

  @Test
  void secretStoreFailureBeforeDispatchIsNotTransient() {
    var failure = new ProviderException("SECRET_STORE_UNAVAILABLE", "message", null,
        ProviderFailure.of(ProviderFailureCategory.TRANSPORT_FAILURE));
    assertThat(ProviderRateLimits.isTransient(failure)).isFalse();
  }

  @Test
  void deterministicRejectionsAreNotTransient() {
    var failures = new ProviderFailure[] {
        ProviderFailure.of(ProviderFailureCategory.INVALID_REQUEST),
        ProviderFailure.of(ProviderFailureCategory.INVALID_CONFIGURATION),
        ProviderFailure.of(ProviderFailureCategory.ACCESS_DENIED),
        ProviderFailure.of(ProviderFailureCategory.RESOURCE_NOT_FOUND),
        ProviderFailure.of(ProviderFailureCategory.REQUEST_TOO_LARGE),
        ProviderFailure.of(ProviderFailureCategory.UNKNOWN),
        ProviderFailure.http(400),
        ProviderFailure.http(401),
        ProviderFailure.http(404),
        ProviderFailure.http(413)};
    for (var failure : failures) {
      var exception = new ProviderException("error", "message", null, failure);
      assertThat(ProviderRateLimits.isTransient(exception)).as(failure.toString()).isFalse();
    }
  }
}
