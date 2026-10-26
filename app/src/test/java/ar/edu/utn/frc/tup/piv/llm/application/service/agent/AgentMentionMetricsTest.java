package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.AgentMentionController;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.AgentMentionRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.MentionAdmission;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent.validation.MentionSenderValidator;
import ar.edu.utn.frc.tup.piv.llm.infrastructure.agent.AgentSelfMentionSanitizer;
import ar.edu.utn.frc.tup.piv.llm.infrastructure.agent.MentionLoopCircuitBreaker;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

@DisplayName("LLM-S18-H01/H02 #4051, #4058 — Métricas del agente por curso")
class AgentMentionMetricsTest {

  // Cohortes válidas: desde #6685 un curso que no es UUID se agrupa en 'unknown'.
  private static final String COURSE_A = "66850000-0000-4000-8000-000000000000";
  private static final String COURSE_B = "66850001-0000-4000-8000-000000000000";
  private static final String COURSE_C = "66850002-0000-4000-8000-000000000000";
  private static final String COURSE_D = "66850003-0000-4000-8000-000000000000";
  private static final String COURSE_E = "66850004-0000-4000-8000-000000000000";
  private static final String COURSE_F = "66850005-0000-4000-8000-000000000000";
  private static final String COURSE_G = "66850006-0000-4000-8000-000000000000";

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
      assertThat(mention(COURSE_A, "th-1", "student")).isEqualTo(HttpStatus.OK);
    }
    assertThat(mention(COURSE_A, "th-1", "student")).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
    assertThat(mention(COURSE_A, "th-1", "student")).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
    assertThat(mention(COURSE_A, "th-1", "student")).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);

    assertThat(count(AgentMentionMetrics.LOOP_SUSPECTED, COURSE_A)).isEqualTo(1);
    assertThat(count(AgentMentionMetrics.LOOP_REJECTED, COURSE_A)).isEqualTo(2);
    assertThat(count(AgentMentionMetrics.LOOP_SUSPECTED, COURSE_B)).isZero();
  }

  @Test
  @DisplayName("La etiqueta es el curso, nunca el hilo")
  void tagIsTheCourseNotTheThread() {
    for (int i = 0; i < 4; i++) {
      mention(COURSE_C, "th-secreto", "teacher");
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
      assertThat(mention(COURSE_D, "th-bot", "bot")).isEqualTo(HttpStatus.NO_CONTENT);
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

    new AgentMentionMetrics().recordLoopSuspected(COURSE_E);
    assertThat(count(AgentMentionMetrics.LOOP_SUSPECTED, COURSE_E)).isZero();
  }

  @Test
  @DisplayName("#4051: cada resultado se cuenta con su etiqueta outcome y el curso")
  void outcomesAreCountedByOutcomeAndCourse() {
    AgentMentionMetrics metrics = new AgentMentionMetrics(registry);
    metrics.recordReceived(COURSE_F);
    for (AgentMentionMetrics.Outcome outcome : AgentMentionMetrics.Outcome.values()) {
      metrics.recordOutcome(outcome, COURSE_F);
    }

    assertThat(count(AgentMentionMetrics.RECEIVED, COURSE_F)).isEqualTo(1);
    assertThat(
            registry.find(AgentMentionMetrics.OUTCOMES).tag(AgentMentionMetrics.COURSE_TAG, COURSE_F)
                .counters())
        .extracting(counter -> counter.getId().getTag(AgentMentionMetrics.OUTCOME_TAG))
        .containsExactlyInAnyOrder(
            "answered", "abstained", "moderation_blocked", "moderation_held",
            "quota_exceeded", "guardrail_blocked", "dropped_role", "course_disabled",
            "loop_suspected", "ai_disabled", "failed");
    new AgentMentionMetrics().recordOutcome(AgentMentionMetrics.Outcome.ANSWERED, COURSE_G);
    assertThat(registry.find(AgentMentionMetrics.OUTCOMES).tag(AgentMentionMetrics.COURSE_TAG, COURSE_G)
        .counters()).isEmpty();
  }

  @Test
  @DisplayName("#6685: 100 menciones con cohortes inválidas distintas abren una sola serie 'unknown'")
  void invalidCohortsCollapseIntoASingleUnknownSeries() {
    for (int i = 0; i < 100; i++) {
      String invalid = "cohorte-invalida-" + i;
      mention(invalid, "th-" + i, "student");
      mention(invalid, "th-bot-" + i, "bot");
    }

    assertThat(registry.find(AgentMentionMetrics.RECEIVED).counters())
        .singleElement()
        .satisfies(
            c -> assertThat(c.getId().getTag(AgentMentionMetrics.COURSE_TAG)).isEqualTo("unknown"));
    assertThat(count(AgentMentionMetrics.RECEIVED, AgentMentionMetrics.UNKNOWN_COURSE))
        .isEqualTo(200);
    assertThat(registry.find(AgentMentionMetrics.OUTCOMES).counters())
        .extracting(c -> c.getId().getTag(AgentMentionMetrics.COURSE_TAG))
        .containsOnly(AgentMentionMetrics.UNKNOWN_COURSE);
  }

  @Test
  @DisplayName("#6685: el bucle (llm.agent.loop.*) también agrupa las cohortes inválidas")
  void loopMetricsAlsoCollapseInvalidCohorts() {
    AgentMentionMetrics metrics = new AgentMentionMetrics(registry);
    for (int i = 0; i < 100; i++) {
      metrics.recordLoopSuspected("no-uuid-" + i);
      metrics.recordLoopRejected("no-uuid-" + i);
    }

    assertThat(registry.find(AgentMentionMetrics.LOOP_SUSPECTED).counters()).hasSize(1);
    assertThat(registry.find(AgentMentionMetrics.LOOP_REJECTED).counters()).hasSize(1);
    assertThat(count(AgentMentionMetrics.LOOP_SUSPECTED, AgentMentionMetrics.UNKNOWN_COURSE))
        .isEqualTo(100);
  }

  @Test
  @DisplayName("#6685: una cohorte válida conserva su serie, normalizada a minúsculas")
  void aValidCohortKeepsItsOwnSeries() {
    AgentMentionMetrics metrics = new AgentMentionMetrics(registry);
    String valid = UUID.randomUUID().toString();

    metrics.recordReceived(valid);
    metrics.recordReceived(" " + valid.toUpperCase(Locale.ROOT) + " ");
    metrics.recordReceived("cohorte-invalida");

    assertThat(count(AgentMentionMetrics.RECEIVED, valid)).isEqualTo(2);
    assertThat(count(AgentMentionMetrics.RECEIVED, AgentMentionMetrics.UNKNOWN_COURSE)).isEqualTo(1);
  }

  @Test
  @DisplayName("#6685: solo el formato canónico 8-4-4-4-12 cuenta como UUID")
  void onlyTheCanonicalUuidFormatIsAccepted() {
    assertThat(new AgentMentionMetrics().course("1-1-1-1-1")).isEqualTo("unknown");
    assertThat(new AgentMentionMetrics().course("6685000z-0000-4000-8000-000000000000")).isEqualTo("unknown");
    assertThat(new AgentMentionMetrics().course(COURSE_A + "0")).isEqualTo("unknown");
    assertThat(new AgentMentionMetrics().course(COURSE_A)).isEqualTo(COURSE_A);
  }

  @Test
  @DisplayName("#6685: UUIDs válidos inventados no abren series sin tope: superado el tope van a 'other'")
  void validButInventedCohortsAreCappedIntoOther() {
    AgentMentionMetrics metrics = new AgentMentionMetrics(registry, 10);
    for (int i = 0; i < 100; i++) {
      metrics.recordReceived(UUID.randomUUID().toString());
    }

    assertThat(registry.find(AgentMentionMetrics.RECEIVED).counters()).hasSize(11);
    assertThat(count(AgentMentionMetrics.RECEIVED, AgentMentionMetrics.OTHER_COURSE)).isEqualTo(90);
  }

  @Test
  @DisplayName("#6685: un curso que ya tiene serie la conserva aunque se llegue al tope")
  void aCourseAdmittedBeforeTheCapKeepsItsSeries() {
    AgentMentionMetrics metrics = new AgentMentionMetrics(registry, 1);
    metrics.recordReceived(COURSE_A);
    metrics.recordReceived(COURSE_B);
    metrics.recordLoopSuspected(COURSE_A);

    assertThat(count(AgentMentionMetrics.RECEIVED, COURSE_A)).isEqualTo(1);
    assertThat(count(AgentMentionMetrics.RECEIVED, AgentMentionMetrics.OTHER_COURSE)).isEqualTo(1);
    assertThat(count(AgentMentionMetrics.LOOP_SUSPECTED, COURSE_A)).isEqualTo(1);
  }

  @Test
  void aNonPositiveCapIsRejectedAtStartup() {
    org.assertj.core.api.Assertions.assertThatThrownBy(() -> new AgentMentionMetrics(registry, 0))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("max-courses");
  }
}
