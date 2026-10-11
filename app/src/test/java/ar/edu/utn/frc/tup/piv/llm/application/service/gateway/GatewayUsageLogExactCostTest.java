package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.model.AiCallEntry;
import ar.edu.utn.frc.tup.piv.llm.application.model.AiDailyUsage;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiCallLogPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog.CallIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog.CallMetrics;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog.CallOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog.Outcome;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** N4, N5 y N6: costo exacto sin double, TIMEOUT cobrado y dato "curso usa IA". */
class GatewayUsageLogExactCostTest {

  private static final UUID COURSE = UUID.fromString("c0a80101-0000-4000-8000-000000000001");

  private final List<AiCallEntry> saved = new ArrayList<>();

  private final AiCallLogPort port =
      new AiCallLogPort() {
        @Override
        public void save(AiCallEntry entry) {
          saved.add(entry);
        }

        @Override
        public List<AiDailyUsage> successfulUsageSince(Instant since) {
          return List.of();
        }
      };

  private GatewayUsageLog log(java.util.function.Function<UUID, Optional<Boolean>> courseAi) {
    var props = new GatewayProperties();
    var prices = new HashMap<String, Double>();
    prices.put("acme", 0.0001);
    props.getPricing().setUsdPer1kTokens(prices);
    return new GatewayUsageLog(
        null,
        new AiCallCostCalculator(props, null),
        AiCallLogWriter.synchronous(port),
        courseAi::apply);
  }

  private static CallOutcome call(Outcome outcome, boolean charged) {
    return new CallOutcome(
        new CallIdentity(ModelFunction.TUTOR, "acme", "m1"),
        new CallMetrics(5L, outcome, 1000, 0, 1, charged));
  }

  @Test
  void summedCostIsExactWhereDoubleWouldDrift() {
    var usage = log(id -> Optional.of(true));

    for (int i = 0; i < 10; i++) {
      usage.record(call(Outcome.OK, false));
    }

    assertThat(usage.summary().getFirst().costUsd()).isEqualByComparingTo("0.001");
    assertThat(usage.recent(1).getFirst().costUsd()).isEqualByComparingTo("0.0001");
    assertThat(usage.costOf("acme", 1000, 0)).isEqualByComparingTo("0.0001");
  }

  @Test
  void timeoutThatChargedTheBudgetIsStoredWithItsCost() {
    log(id -> Optional.of(true)).record(call(Outcome.TIMEOUT, true));

    assertThat(saved.getFirst().measure().outcome()).isEqualTo("TIMEOUT");
    assertThat(saved.getFirst().measure().costUsd()).isEqualByComparingTo("0.0001");
  }

  @Test
  void timeoutThatDidNotChargeTheBudgetCostsNothing() {
    log(id -> Optional.of(true)).record(call(Outcome.TIMEOUT, false));

    assertThat(saved.getFirst().measure().costUsd()).isEqualByComparingTo(BigDecimal.ZERO);
  }

  @Test
  void unknownCourseAiDataIsTreatedAsCourseWithAi() {
    log(id -> Optional.empty())
        .record(call(Outcome.OK, false), new AiCallAttribution(AiCallDomain.TUTOR, COURSE, null));

    assertThat(saved.getFirst().courseAiEnabled()).isTrue();
  }

  @Test
  void courseWithoutAiIsMarkedAndLookedUpByItsCohort() {
    var asked = new ArrayList<UUID>();
    log(
            id -> {
              asked.add(id);
              return Optional.of(false);
            })
        .record(call(Outcome.OK, false), new AiCallAttribution(AiCallDomain.AGENT, COURSE, null));

    assertThat(saved.getFirst().courseAiEnabled()).isFalse();
    assertThat(asked).containsExactly(COURSE);
  }

  @Test
  void callWithoutCourseNeverAsksForCourseData() {
    var asked = new ArrayList<UUID>();
    log(
            id -> {
              asked.add(id);
              return Optional.of(false);
            })
        .record(call(Outcome.OK, false));

    assertThat(saved.getFirst().courseAiEnabled()).isNull();
    assertThat(asked).isEmpty();
  }
}
