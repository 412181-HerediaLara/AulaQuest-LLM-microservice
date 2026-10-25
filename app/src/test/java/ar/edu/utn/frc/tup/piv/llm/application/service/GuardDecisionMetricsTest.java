package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class GuardDecisionMetricsTest {
  private final UUID course = UUID.randomUUID();
  private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

  @Test
  void distinguishesNoAiFromUnknownWithNoIdentityLabels() {
    for (var mode : new CourseAiMode[] {CourseAiMode.NO_AI, CourseAiMode.UNKNOWN}) {
      var guard = guard(mode, null);
      assertThatThrownBy(() -> guard.requireAi(course, AiCallDomain.TUTOR))
          .isInstanceOf(CourseAiDisabledException.class);
      assertThat(meters.get("llm.guard.decision").tags("mode", mode.name(),
          "capability", "tutor", "decision", "BLOCKED").counter().count()).isEqualTo(1);
    }
    assertThat(meters.getMeters()).allSatisfy(meter ->
        assertThat(meter.getId().getTags()).extracting("key")
            .containsExactlyInAnyOrder("mode", "capability", "decision"));
  }

  @Test
  void recordsAiAllowedAndLocalRagWithoutChangingTheDecision() {
    var local = mock(InProcessEmbeddings.class);
    when(local.forCourse(course)).thenReturn(true);
    assertThat(guard(CourseAiMode.AI_ENABLED, null).ragAccess(course)).isEqualTo(CourseAiGuard.RagAccess.AI_ENABLED);
    assertThat(guard(CourseAiMode.UNKNOWN, local).ragAccess(course)).isEqualTo(CourseAiGuard.RagAccess.IN_PROCESS);
    assertThat(guard(CourseAiMode.NO_AI, null).ragAccess(course)).isEqualTo(CourseAiGuard.RagAccess.BLOCKED);
    assertThat(guard(CourseAiMode.AI_ENABLED, null).allows(course)).isTrue();
    assertThat(guard(CourseAiMode.NO_AI, null).allows(course)).isFalse();
    guard(CourseAiMode.AI_ENABLED, null).requireAi(course, AiCallDomain.GENERATOR);
    assertThat(meters.get("llm.guard.decision").tags("mode", "UNKNOWN",
        "capability", "rag", "decision", "IN_PROCESS").counter().count()).isEqualTo(1);
  }

  @Test
  void nullDomainKeepsTheExistingDecisionAndUsesUnattributedInMetrics() {
    assertThatThrownBy(() -> guard(CourseAiMode.NO_AI, null).requireAi(course, null))
        .isInstanceOf(CourseAiDisabledException.class);
    guard(CourseAiMode.AI_ENABLED, null).requireAi(course, null);
    assertThat(meters.get("llm.guard.decision").tags("mode", "NO_AI",
        "capability", "unattributed", "decision", "BLOCKED").counter().count()).isEqualTo(1);
    assertThat(meters.get("llm.guard.decision").tags("mode", "AI_ENABLED",
        "capability", "unattributed", "decision", "ALLOWED").counter().count()).isEqualTo(1);
  }

  @Test
  void missingMetricsRegistryDoesNotAffectTheGuardDecision() {
    var telemetry = new GuardDecisionMetrics(null);
    var allowed = new CourseAiGuard(id -> CourseAiMode.AI_ENABLED,
        id -> CalibrationPermission.ALLOWED, null, telemetry);
    allowed.requireAi(course, AiCallDomain.TUTOR);
    var blocked = new CourseAiGuard(id -> CourseAiMode.NO_AI,
        id -> CalibrationPermission.DENIED, null, telemetry);
    assertThatThrownBy(() -> blocked.requireAi(course, AiCallDomain.TUTOR))
        .isInstanceOf(CourseAiDisabledException.class);
  }

  @Test
  void springCanCreateTelemetryWithoutAnyMetricsRegistry() {
    try (var context = new org.springframework.context.annotation.AnnotationConfigApplicationContext(
        GuardDecisionMetrics.class)) {
      context.getBean(GuardDecisionMetrics.class).record(CourseAiMode.NO_AI, "tutor", "BLOCKED");
    }
  }

  private CourseAiGuard guard(CourseAiMode mode, InProcessEmbeddings embeddings) {
    return new CourseAiGuard(id -> mode, id -> CalibrationPermission.ALLOWED,
        embeddings, new GuardDecisionMetrics(meters));
  }
}
