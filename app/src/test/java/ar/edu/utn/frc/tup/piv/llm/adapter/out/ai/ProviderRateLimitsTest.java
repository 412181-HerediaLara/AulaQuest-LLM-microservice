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
}
