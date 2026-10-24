package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag.github;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositoryLimits;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class RepositoryPropertiesTest {

  @Test
  void usesThirtySecondsByDefault() {
    assertThat(properties(null).effectiveTimeout()).isEqualTo(Duration.ofSeconds(30));
  }

  @Test
  void usesTheConfiguredTimeout() {
    assertThat(properties(Duration.ofSeconds(5)).effectiveTimeout())
        .isEqualTo(Duration.ofSeconds(5));
  }

  @Test
  void fallsBackWhenTheTimeoutIsNotPositive() {
    assertThat(properties(Duration.ZERO).effectiveTimeout()).isEqualTo(Duration.ofSeconds(30));
    assertThat(properties(Duration.ofSeconds(-1)).effectiveTimeout())
        .isEqualTo(Duration.ofSeconds(30));
  }

  @Test
  void exposesTheConfiguredLimits() {
    assertThat(properties(null).limits())
        .isEqualTo(new RepositoryLimits(200, 10_000_000, 5_000_000, 10));
  }

  private static RepositoryProperties properties(Duration timeout) {
    return new RepositoryProperties(
        "https://api.github.com", "", 200, 10_000_000, 5_000_000, 10, false, timeout);
  }
}
