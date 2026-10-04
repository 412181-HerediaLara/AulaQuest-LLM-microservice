package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.AgentMentionController;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.AgentMentionRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.MentionAdmission;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.validation.MentionSenderValidator;
import ar.edu.utn.frc.tup.piv.llm.infrastructure.agent.AgentSelfMentionSanitizer;
import ar.edu.utn.frc.tup.piv.llm.infrastructure.agent.MentionLoopCircuitBreaker;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

@DisplayName("LLM-S18-H01/H02 #4051, #4058 — Métricas del agente por curso")
class AgentMentionMetricsTest {

  private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
  private final AgentMentionController controller =
      new AgentMentionController(
          null,
          new MentionSenderValidator(),
          new MentionLoopCircuitBreaker(),
          new AgentSelfMentionSanitizer(),
          new MentionAdmission(null, null, new AgentMentionMetrics(registry)));

  private double count(String name, String course) {
    var counter =
        registry.find(name).tag(AgentMentionMetrics.COURSE_TAG, course).counter();
    return counter == null ? 0 : counter.count();
  }

  private HttpStatus mention(String course, String thread, String role) {
    return (HttpStatus)
        controller
            .handleMention(new AgentMentionRequest("m", course, thread, role, "st", "@agente"))
            .getStatusCode();
  }

  @Test
  @DisplayName("Abrir el circuito cuenta un LOOP_SUSPECTED del curso; las siguientes, rechazos")
  void tripAndRejectionsAreCountedByCourse() {
    for (int i = 0; i < 3; i++) {
      assertThat(mention("curso-a", "th-1", "student")).isEqualTo(HttpStatus.OK);
    }
    assertThat(mention("curso-a", "th-1", "student")).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
    assertThat(mention("curso-a", "th-1", "student")).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
    assertThat(mention("curso-a", "th-1", "student")).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);

    assertThat(count(AgentMentionMetrics.LOOP_SUSPECTED, "curso-a")).isEqualTo(1);
    assertThat(count(AgentMentionMetrics.LOOP_REJECTED, "curso-a")).isEqualTo(2);
    assertThat(count(AgentMentionMetrics.LOOP_SUSPECTED, "curso-b")).isZero();
  }

  @Test
  @DisplayName("La etiqueta es el curso, nunca el hilo")
  void tagIsTheCourseNotTheThread() {
    for (int i = 0; i < 4; i++) {
      mention("curso-c", "th-secreto", "teacher");
    }
    assertThat(registry.find(AgentMentionMetrics.LOOP_SUSPECTED).counter().getId().getTags())
        .extracting(tag -> tag.getKey())
        .containsExactly(AgentMentionMetrics.COURSE_TAG);
    assertThat(registry.find(AgentMentionMetrics.LOOP_SUSPECTED).tag("thread_id", "th-secreto").counter())
        .isNull();
  }

  @Test
  @DisplayName("Los descartes por rol no cuentan como bucle")
  void silentDropsAreNotCounted() {
    for (int i = 0; i < 10; i++) {
      assertThat(mention("curso-d", "th-bot", "bot")).isEqualTo(HttpStatus.NO_CONTENT);
    }
    assertThat(registry.find(AgentMentionMetrics.LOOP_SUSPECTED).counters()).isEmpty();
  }

  @Test
  @DisplayName("Sin curso usa 'unknown'; sin registro no falla")
  void missingCourseAndMissingRegistry() {
    AgentMentionMetrics metrics = new AgentMentionMetrics(registry);
    metrics.recordLoopSuspected(null);
    metrics.recordLoopRejected("  ");
    assertThat(count(AgentMentionMetrics.LOOP_SUSPECTED, AgentMentionMetrics.UNKNOWN_COURSE)).isEqualTo(1);
    assertThat(count(AgentMentionMetrics.LOOP_REJECTED, AgentMentionMetrics.UNKNOWN_COURSE)).isEqualTo(1);

    new AgentMentionMetrics().recordLoopSuspected("curso-e");
    assertThat(count(AgentMentionMetrics.LOOP_SUSPECTED, "curso-e")).isZero();
  }

  @Test
  @DisplayName("#4051: cada resultado se cuenta con su etiqueta outcome y el curso")
  void outcomesAreCountedByOutcomeAndCourse() {
    AgentMentionMetrics metrics = new AgentMentionMetrics(registry);
    metrics.recordReceived("curso-f");
    for (AgentMentionMetrics.Outcome outcome : AgentMentionMetrics.Outcome.values()) {
      metrics.recordOutcome(outcome, "curso-f");
    }

    assertThat(count(AgentMentionMetrics.RECEIVED, "curso-f")).isEqualTo(1);
    assertThat(
            registry.find(AgentMentionMetrics.OUTCOMES).tag(AgentMentionMetrics.COURSE_TAG, "curso-f")
                .counters())
        .extracting(counter -> counter.getId().getTag(AgentMentionMetrics.OUTCOME_TAG))
        .containsExactlyInAnyOrder(
            "answered", "abstained", "moderation_blocked", "moderation_held",
            "quota_exceeded", "guardrail_blocked", "dropped_role", "course_disabled",
            "loop_suspected");
    new AgentMentionMetrics().recordOutcome(AgentMentionMetrics.Outcome.ANSWERED, "curso-g");
    assertThat(registry.find(AgentMentionMetrics.OUTCOMES).tag(AgentMentionMetrics.COURSE_TAG, "curso-g")
        .counters()).isEmpty();
  }
}
