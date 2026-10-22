package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class AiCallDomainTest {

  @Test
  void parsesEveryClosedListValueCaseInsensitively() {
    for (AiCallDomain domain : AiCallDomain.values()) {
      assertThat(AiCallDomain.parse(domain.wire())).isEqualTo(domain);
      assertThat(AiCallDomain.parse(" " + domain.wire().toUpperCase(java.util.Locale.ROOT) + " "))
          .isEqualTo(domain);
    }
  }

  @Test
  void authoringIsAWireResolvableDomain() {
    assertThat(AiCallDomain.AUTHORING.wire()).isEqualTo("authoring");
    assertThat(AiCallDomain.parse("authoring")).isEqualTo(AiCallDomain.AUTHORING);
  }

  @Test
  void missingDomainIsUnattributed() {
    assertThat(AiCallDomain.parse(null)).isEqualTo(AiCallDomain.UNATTRIBUTED);
    assertThat(AiCallDomain.parse("  ")).isEqualTo(AiCallDomain.UNATTRIBUTED);
  }

  @Test
  void rejectsDomainOutsideTheClosedList() {
    assertThatThrownBy(() -> AiCallDomain.parse("crypto_mining"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("crypto_mining");
  }

  @Test
  void attributionWithoutDomainDefaultsToUnattributed() {
    var attribution = new AiCallAttribution(null, UUID.randomUUID(), null);
    assertThat(attribution.domain()).isEqualTo(AiCallDomain.UNATTRIBUTED);
    assertThat(AiCallAttribution.NONE.courseCohortId()).isNull();
    assertThat(AiCallAttribution.NONE.userId()).isNull();
  }
}
