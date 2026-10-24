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

  @Test
  void redactsTheTokenFromToString() {
    RepositoryProperties properties = new RepositoryProperties(
        "https://api.github.com", "ghp_secreto", 10, 1_000L, 500L, 4, false,
        Duration.ofSeconds(30));

    assertThat(properties.toString())
        .contains("token=***")
        .doesNotContain("ghp_secreto");
  }

  @Test
  void anEmptyTokenIsShownAsEmpty() {
    RepositoryProperties properties = new RepositoryProperties(
        "https://api.github.com", "", 10, 1_000L, 500L, 4, false,
        Duration.ofSeconds(30));

    assertThat(properties.toString()).contains("token=").doesNotContain("***");
  }

  private static RepositoryProperties properties(Duration timeout) {
    return new RepositoryProperties(
        "https://api.github.com", "", 200, 10_000_000, 5_000_000, 10, false, timeout);
  }
}
