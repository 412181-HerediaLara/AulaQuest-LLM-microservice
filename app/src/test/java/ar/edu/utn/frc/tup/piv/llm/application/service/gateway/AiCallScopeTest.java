package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AiCallScopeTest {

  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID USER = UUID.randomUUID();

  @Test
  void withoutAScopeTheCallIsUnattributed() {
    assertThat(AiCallScope.current()).isEqualTo(AiCallAttribution.NONE);
  }

  @Test
  void theBodySeesTheAttributionAndItsResultIsReturned() {
    var attribution = new AiCallAttribution(AiCallDomain.TUTOR, COURSE, USER);

    var seen = AiCallScope.with(attribution, AiCallScope::current);

    assertThat(seen).isEqualTo(attribution);
    assertThat(AiCallScope.current()).isEqualTo(AiCallAttribution.NONE);
  }

  @Test
  void aNestedScopeRestoresTheOuterOneWhenItEnds() {
    var outer = new AiCallAttribution(AiCallDomain.TUTOR, COURSE, USER);
    var inner = new AiCallAttribution(AiCallDomain.GENERATOR, COURSE, null);

    AiCallScope.with(
        outer,
        () -> {
          assertThat(AiCallScope.with(inner, AiCallScope::current)).isEqualTo(inner);
          assertThat(AiCallScope.current()).isEqualTo(outer);
          return null;
        });

    assertThat(AiCallScope.current()).isEqualTo(AiCallAttribution.NONE);
  }

  @Test
  void aFailingBodyStillClosesTheScope() {
    var attribution = new AiCallAttribution(AiCallDomain.AGENT, COURSE, USER);

    assertThatThrownBy(
            () ->
                AiCallScope.with(
                    attribution,
                    () -> {
                      throw new IllegalStateException("fallo");
                    }))
        .isInstanceOf(IllegalStateException.class);

    assertThat(AiCallScope.current()).isEqualTo(AiCallAttribution.NONE);
  }

  @Test
  void lenientAttributionKeepsValidIdsAndDropsTheRest() {
    var valid = AiCallAttribution.lenient(AiCallDomain.AGENT, COURSE.toString(), " " + USER + " ");
    var invalid = AiCallAttribution.lenient(AiCallDomain.AGENT, "no-es-uuid", "  ");
    var missing = AiCallAttribution.lenient(null, null, null);

    assertThat(valid.courseCohortId()).isEqualTo(COURSE);
    assertThat(valid.userId()).isEqualTo(USER);
    assertThat(invalid.courseCohortId()).isNull();
    assertThat(invalid.userId()).isNull();
    assertThat(missing).isEqualTo(AiCallAttribution.NONE);
  }
}
