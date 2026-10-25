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
        .isEqualTo(new RepositoryLimits(200, 10_485_760, 5_242_880, 10));
  }

  @Test
  void redactsTheTokenFromToString() {
    RepositoryProperties properties = properties(Duration.ofSeconds(30));
    properties.setToken("ghp_secreto");

    assertThat(properties.toString())
        .contains("token=***")
        .doesNotContain("ghp_secreto");
  }

  @Test
  void anEmptyTokenIsShownAsEmpty() {
    RepositoryProperties properties = properties(Duration.ofSeconds(30));

    assertThat(properties.toString()).contains("token=").doesNotContain("***");
  }

  private static RepositoryProperties properties(Duration timeout) {
    RepositoryProperties properties = new RepositoryProperties();
    properties.setTimeout(timeout);
    return properties;
  }
}
