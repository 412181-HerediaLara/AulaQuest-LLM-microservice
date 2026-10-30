package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.model.AiCallEntry;
import ar.edu.utn.frc.tup.piv.llm.application.model.AiDailyUsage;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiCallLogPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog.CallIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog.CallMetrics;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog.CallOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog.Outcome;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.dao.DataAccessResourceFailureException;

class GatewayUsageLogPersistenceTest {

  private static final UUID COURSE = UUID.fromString("c0a80101-0000-4000-8000-000000000001");
  private static final UUID USER = UUID.fromString("7b1d6c1e-4d7a-4f4e-9a55-0c2f1d3b8a10");

  private final List<AiCallEntry> saved = new ArrayList<>();
  private boolean failOnSave;

  private final AiCallLogPort port =
      new AiCallLogPort() {
        @Override
        public void save(AiCallEntry entry) {
          if (failOnSave) {
            throw new DataAccessResourceFailureException("base caída");
          }
          saved.add(entry);
        }

        @Override
        public List<AiDailyUsage> successfulUsageSince(Instant since) {
          return List.of();
        }
      };

  private GatewayUsageLog log(Optional<Boolean> courseAiEnabled) {
    var props = new GatewayProperties();
    var prices = new HashMap<String, Double>();
    prices.put("acme", 0.0006);
    props.getPricing().setUsdPer1kTokens(prices);
    return new GatewayUsageLog(
        null,
        new AiCallCostCalculator(props, null),
        AiCallLogWriter.synchronous(port),
        courseId -> courseAiEnabled);
  }

  private GatewayUsageLog logWithMode(CourseAiMode mode) {
    var props = new GatewayProperties();
    var prices = new HashMap<String, Double>();
    prices.put("acme", 0.0006);
    props.getPricing().setUsdPer1kTokens(prices);
    return new GatewayUsageLog(
        null,
        new AiCallCostCalculator(props, null),
        AiCallLogWriter.synchronous(port),
        null,
        courseId -> mode);
  }

  private static CallOutcome call(Outcome outcome) {
    return new CallOutcome(
        new CallIdentity(ModelFunction.TUTOR, "acme", "m1"), new CallMetrics(120L, outcome, 675, 85, 2));
  }

  @AfterEach
  void clearMdc() {
    MDC.clear();
  }

  @Test
  void persistsTutorCallWithDomainCourseUserAndExactCost() {
    var attribution = new AiCallAttribution(AiCallDomain.TUTOR, COURSE, USER);

    log(Optional.of(true)).record(call(Outcome.OK), attribution);

    assertThat(saved).hasSize(1);
    var entry = saved.getFirst();
    assertThat(entry.call().function()).isEqualTo(ModelFunction.TUTOR);
    assertThat(entry.call().provider()).isEqualTo("acme");
    assertThat(entry.call().model()).isEqualTo("m1");
    assertThat(entry.attribution()).isEqualTo(attribution);
    assertThat(entry.courseAiEnabled()).isTrue();
    assertThat(entry.measure().costUsd()).isEqualByComparingTo("0.000456");
    assertThat(entry.measure().inputTokens()).isEqualTo(675);
    assertThat(entry.measure().outputTokens()).isEqualTo(85);
    assertThat(entry.measure().latencyMs()).isEqualTo(120L);
    assertThat(entry.measure().outcome()).isEqualTo("OK");
    assertThat(entry.measure().attempts()).isEqualTo(2);
    assertThat(entry.occurredAt()).isBetween(Instant.now().minus(Duration.ofMinutes(1)), Instant.now());
  }

  @Test
  void callWithoutAttributionIsStillRecordedAsUnattributedWithoutCourse() {
    log(Optional.of(true)).record(call(Outcome.OK));

    var entry = saved.getFirst();
    assertThat(entry.attribution().domain()).isEqualTo(AiCallDomain.UNATTRIBUTED);
    assertThat(entry.attribution().courseCohortId()).isNull();
    assertThat(entry.attribution().userId()).isNull();
    assertThat(entry.courseAiEnabled()).isNull();
  }

  @Test
  void courseWithoutAiDataIsRecordedAsWithAiOnPurpose() {
    log(Optional.empty()).record(call(Outcome.OK), new AiCallAttribution(AiCallDomain.AGENT, COURSE, null));

    assertThat(saved.getFirst().courseAiEnabled()).isTrue();
  }

  @Test
  void courseAiEnabledFollowsTheGlobalSettingWhenThereIsACourse() {
    log(Optional.of(false)).record(call(Outcome.OK), new AiCallAttribution(AiCallDomain.AGENT, COURSE, null));

    assertThat(saved.getFirst().courseAiEnabled()).isFalse();
  }

  @Test
  void courseAiEnabledFollowsCourseAiModePortWhenProvided() {
    logWithMode(CourseAiMode.AI_ENABLED).record(call(Outcome.OK), new AiCallAttribution(AiCallDomain.AGENT, COURSE, null));
    assertThat(saved.getFirst().courseAiEnabled()).isTrue();
    saved.clear();

    logWithMode(CourseAiMode.NO_AI).record(call(Outcome.OK), new AiCallAttribution(AiCallDomain.AGENT, COURSE, null));
    assertThat(saved.getFirst().courseAiEnabled()).isFalse();
    saved.clear();

    logWithMode(CourseAiMode.UNKNOWN).record(call(Outcome.OK), new AiCallAttribution(AiCallDomain.AGENT, COURSE, null));
    assertThat(saved.getFirst().courseAiEnabled()).isNull();
  }

  @Test
  void failedCallsAreStoredWithZeroCost() {
    log(Optional.of(true)).record(call(Outcome.PROVIDER_ERROR));

    assertThat(saved.getFirst().measure().costUsd()).isEqualByComparingTo(BigDecimal.ZERO);
    assertThat(saved.getFirst().measure().outcome()).isEqualTo("PROVIDER_ERROR");
  }

  @Test
  void failureToPersistNeverBreaksTheAiCall() {
    failOnSave = true;
    var usage = log(Optional.of(true));

    usage.record(call(Outcome.OK));

    assertThat(saved).isEmpty();
    assertThat(usage.recent(10)).hasSize(1);
  }

  @Test
  void carriesTraceContextAndTruncatesOversizedRequestId() {
    MDC.put(TraceContext.REQUEST_ID_MDC_KEY, "r".repeat(201));
    MDC.put(TraceContext.TRACEPARENT_MDC_KEY, "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01");

    log(Optional.of(true)).record(call(Outcome.OK));

    assertThat(saved.getFirst().trace().requestId()).hasSize(200);
    assertThat(saved.getFirst().trace().traceparent())
        .isEqualTo("00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01");
  }

  @Test
  void entryHasNoFieldThatCouldHoldPromptOrResponseText() {
    var componentNames = new ArrayList<String>();
    for (Class<?> type :
        new Class<?>[] {
          AiCallEntry.class, AiCallEntry.Call.class, AiCallEntry.Measure.class, AiCallEntry.Trace.class
        }) {
      for (var component : type.getRecordComponents()) {
        componentNames.add(component.getName().toLowerCase(Locale.ROOT));
      }
    }

    assertThat(componentNames)
        .noneMatch(
            name ->
                name.contains("prompt")
                    || name.contains("response")
                    || name.contains("content")
                    || name.contains("text")
                    || name.contains("message"));
  }

  @Test
  void executorPropagatesAttributionFromTheSpecToTheStoredCall() {
    var usage = log(Optional.of(true));
    var executor = new GatewayExecutor(GatewayPolicy.disabled(), new GatewayBudget(), usage);
    var attribution = new AiCallAttribution(AiCallDomain.EVALUATOR, COURSE, USER);
    var spec =
        new GatewayExecutor.Spec<>(
            new GatewayExecutor.Target(ModelFunction.EVALUATOR, "acme", "m1"),
            new GatewayExecutor.Execution<>(
                10,
                Duration.ofSeconds(1),
                new GatewayExecutor.Callbacks<String>(() -> "ok", ignored -> new int[] {10, 5}, ignored -> { })),
            new GatewayExecutor.FailurePolicy("timeout", "falló", IllegalStateException::new, false),
            attribution);

    assertThat(executor.run(spec)).isEqualTo("ok");

    assertThat(saved).hasSize(1);
    assertThat(saved.getFirst().attribution()).isEqualTo(attribution);
    assertThat(saved.getFirst().measure().inputTokens()).isEqualTo(10);
  }

  @Test
  void specWithoutAttributionKeepsWorkingAndIsUnattributed() {
    var executor = new GatewayExecutor(GatewayPolicy.disabled(), new GatewayBudget(), log(Optional.of(true)));
    var spec =
        new GatewayExecutor.Spec<>(
            new GatewayExecutor.Target(ModelFunction.MODERATOR, "acme", "m1"),
            new GatewayExecutor.Execution<>(
                4,
                Duration.ofSeconds(1),
                new GatewayExecutor.Callbacks<String>(() -> "ok", null, ignored -> { })),
            new GatewayExecutor.FailurePolicy("timeout", "falló", IllegalStateException::new, false));

    executor.run(spec);

    assertThat(saved.getFirst().attribution()).isEqualTo(AiCallAttribution.NONE);
    assertThat(saved.getFirst().attribution().domain()).isEqualTo(AiCallDomain.UNATTRIBUTED);
  }
}
