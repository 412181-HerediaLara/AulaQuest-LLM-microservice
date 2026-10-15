package ar.edu.utn.frc.tup.piv.llm.domain.evaluation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class EffectiveEvaluationProfileTest {
  @Test
  void acceptsOnlyLowercaseSha256AndRequiredProfileFields() {
    var profile = new CompiledEffectiveEvaluationProfile(UUID.randomUUID(), "c1/p1/s1",
        "a".repeat(64), "{}");
    assertThat(profile.profileHash()).matches("[0-9a-f]{64}");
    assertThatThrownBy(() -> new CompiledEffectiveEvaluationProfile(UUID.randomUUID(), "v",
        "A".repeat(64), "{}"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void hashesCanonicalUtf8ToLowercaseSha256() {
    assertThat(ProfileHash.sha256("{}"))
        .isEqualTo("44136fa355b3678a1146ad16f7e8649e94fb4fc21fe77e8310c060f61caaff8a");
  }
}
