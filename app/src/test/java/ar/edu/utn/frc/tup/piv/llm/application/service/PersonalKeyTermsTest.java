package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** Los términos salen de recursos versionados {@code terms/personal-key/vN.md} (en los tests, v1 y v2). */
class PersonalKeyTermsTest {
  private static final String PATTERN = "classpath*:terms/personal-key/v*.md";

  @Test
  void withoutConfigurationTheHighestVersionIsTheCurrentOne() {
    var current = new PersonalKeyTerms("").current();

    assertThat(current.version()).isEqualTo("v2");
    assertThat(current.text()).contains("Segunda versión de prueba");
  }

  @Test
  void aConfiguredVersionWinsOverTheHighestOne() {
    var terms = new PersonalKeyTerms(" v1 ");

    assertThat(terms.current().version()).isEqualTo("v1");
    assertThat(terms.isCurrent("v1")).isTrue();
    assertThat(terms.isCurrent("v2")).isFalse();
  }

  @Test
  void onlyTheExactCurrentVersionIsAccepted() {
    var terms = new PersonalKeyTerms("");

    assertThat(terms.isCurrent("v2")).isTrue();
    assertThat(terms.isCurrent(" v2 ")).isTrue();
    assertThat(terms.isCurrent("v1")).isFalse();
    assertThat(terms.isCurrent("")).isFalse();
    assertThat(terms.isCurrent(null)).isFalse();
  }

  @Test
  void aConfiguredVersionThatIsNotPublishedFailsClosed() {
    assertThatThrownBy(() -> new PersonalKeyTerms("v9").current()).isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("v9");
  }

  @Test
  void withoutPublishedTermsNoKeyCanBeActivated() {
    var terms = new PersonalKeyTerms("", "classpath*:terms/inexistente/v*.md");

    assertThatThrownBy(terms::current).isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> terms.isCurrent("v1")).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void theCurrentVersionIsReadOnce() {
    var terms = new PersonalKeyTerms("", PATTERN);

    assertThat(terms.current()).isSameAs(terms.current());
  }
}
