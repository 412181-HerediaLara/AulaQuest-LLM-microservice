package ar.edu.utn.frc.tup.piv.llm.it;

import static ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction.TUTOR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.model.AiDailyUsage;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiCallLogPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayBudgetPort.BudgetPolicyChange;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayBudgetPort.BudgetPolicyChangeAudit;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayBudgetPort.BudgetPolicyLimits;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayBudgetPort.BudgetPolicyTrace;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudget;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudgetProperties;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Prueba SQL real de políticas vigentes y reconstrucción del uso por organización. */
class TutorBudgetOrganizationPolicyIT extends AbstractIntegrationIT {
  private static final Instant START = Instant.parse("2031-03-10T00:00:00Z");
  private static final Instant AT = START.plusSeconds(3600);
  private static final String INSERT = """
      insert into llm.ai_call_log
        (organization_id, occurred_at, function_key, provider, model, domain, credential_scope,
         input_tokens, output_tokens, cost_usd, latency_ms, outcome, attempts)
      values (?, ?, 'TUTOR', ?, 'fixture-tutor-budget', 'tutor', ?::llm.provider_credential_scope,
        ?, ?, ?, 1, ?, 1)
      """;
  private final UUID organizationA = UUID.randomUUID();
  private final UUID organizationB = UUID.randomUUID();
  @Autowired private GatewayBudgetPort policies;
  @Autowired private AiCallLogPort callLog;

  @AfterEach
  void cleanup() {
    jdbc.update("delete from llm.ai_call_log where organization_id in (?, ?)", organizationA, organizationB);
    jdbc.update("delete from llm.gateway_budget_policies where organization_id in (?, ?)", organizationA, organizationB);
  }

  @Test
  void policiesFromAnotherOrganizationAreNeverUsedAsFallback() {
    save(organizationA, 0, 100, "1");
    var budget = budget();

    in(organizationA, () -> {
      assertThat(policies.currentLimits(TUTOR)).hasValueSatisfying(policy -> assertThat(policy.maxCalls()).isZero());
      assertThatThrownBy(() -> budget.check(TUTOR)).isInstanceOf(BudgetExceededException.class);
    });
    in(organizationB, () -> {
      assertThat(policies.currentLimits(TUTOR)).isEmpty();
      assertThat(budget.snapshot(TUTOR).limit().maxCalls()).isEqualTo(5000);
      assertThatCode(() -> budget.check(TUTOR)).doesNotThrowAnyException();
    });
  }

  @Test
  void replacingAnActivePolicyOnlyChangesItsOwnOrganization() {
    save(organizationA, 2, 100, "1.000001");
    save(organizationB, 7, 200, "2.000002");
    save(organizationA, 3, 110, "1.000003");
    var budget = budget();

    in(organizationA, () -> {
      assertThat(policies.currentLimits(TUTOR)).hasValueSatisfying(policy -> {
        assertThat(policy.maxCalls()).isEqualTo(3);
        assertThat(policy.maxTokens()).isEqualTo(110);
        assertThat(policy.maxCostUsd()).isEqualByComparingTo("1.000003");
      });
      assertThat(policies.listPolicies()).hasSize(2);
      assertThat(budget.snapshot(TUTOR).limit().maxCalls()).isEqualTo(3);
    });
    in(organizationB, () -> {
      assertThat(policies.listPolicies()).hasSize(1);
      assertThat(budget.snapshot(TUTOR).limit().maxCalls()).isEqualTo(7);
      assertThat(budget.snapshot(TUTOR).limit().maxCostUsd()).isEqualByComparingTo("2.000002");
    });
  }

  @Test
  void dailyRestoreUsesIndependentTokensAndCostForEachOrganization() {
    save(organizationA, 100, 100, "10");
    save(organizationB, 100, 100, "10");
    insert(organizationA, AT, "fake", "GLOBAL", 70, 30, "0.05", "OK");
    insert(organizationB, AT, "fake", "COURSE", 70, 29, "0.06", "VALID");
    var restarted = budget();
    restarted.restore(usage());

    in(organizationA, () -> {
      assertThat(restarted.snapshot(TUTOR).calls()).isEqualTo(1);
      assertThat(restarted.snapshot(TUTOR).costUsd()).isEqualByComparingTo("0.05");
      assertThatThrownBy(() -> restarted.check(TUTOR)).isInstanceOf(BudgetExceededException.class);
    });
    in(organizationB, () -> {
      assertThat(restarted.snapshot(TUTOR).calls()).isEqualTo(1);
      assertThat(restarted.snapshot(TUTOR).costUsd()).isEqualByComparingTo("0.06");
      assertThatCode(() -> restarted.check(TUTOR)).doesNotThrowAnyException();
    });
  }

  @Test
  void oneKnownTokenComponentIsNotLostWhenTheProviderOmitsTheOther() {
    insert(organizationA, AT, "fake", "GLOBAL", 31, null, "0.01", "OK");
    insert(organizationA, AT, "fake", "GLOBAL", null, 17, "0.02", "VALID");
    insert(organizationA, AT, "fake", "GLOBAL", null, null, "0.03", "OK");

    assertThat(usage()).singleElement().satisfies(result -> {
      assertThat(result.organizationId()).isEqualTo(organizationA);
      assertThat(result.calls()).isEqualTo(3);
      assertThat(result.tokens()).isEqualTo(48);
      assertThat(result.costUsd()).isEqualByComparingTo("0.06");
    });
  }

  @Test
  void theSqlSumDoesNotOverflowWhenBothTokenComponentsAreLarge() {
    insert(organizationA, AT, "fake", "GLOBAL", Integer.MAX_VALUE, Integer.MAX_VALUE, "0", "OK");

    assertThat(usage()).singleElement().extracting(AiDailyUsage::tokens).isEqualTo(4_294_967_294L);
  }

  @Test
  void theExactUtcStartIncludesOnlyUsageFromTheRequestedWindow() {
    insert(organizationA, START.minusSeconds(1), "fake", "GLOBAL", 100, 200, "1", "OK");
    insert(organizationA, START, "fake", "GLOBAL", 10, 20, "0.10", "OK");
    insert(organizationA, START.plusSeconds(1), "fake", "GLOBAL", 1, 2, "0.01", "OK");

    assertThat(usage()).singleElement().satisfies(result -> {
      assertThat(result.calls()).isEqualTo(2);
      assertThat(result.tokens()).isEqualTo(33);
      assertThat(result.costUsd()).isEqualByComparingTo("0.11");
    });
  }

  @Test
  void paidTimeoutsCountButUnchargedFailuresDoNotUseTheDailyTokenAllowance() {
    insert(organizationA, AT, "fake", "GLOBAL", 10, 20, "0.10", "OK");
    insert(organizationA, AT, "fake", "GLOBAL", 2, 3, "0.02", "TIMEOUT");
    insert(organizationA, AT, "fake", "GLOBAL", 800, 900, "0", "TIMEOUT");
    insert(organizationA, AT, "fake", "GLOBAL", 400, 500, "0", "PROVIDER_ERROR");

    assertThat(usage()).singleElement().satisfies(result -> {
      assertThat(result.calls()).isEqualTo(2);
      assertThat(result.tokens()).isEqualTo(35);
      assertThat(result.costUsd()).isEqualByComparingTo("0.12");
    });
  }

  @Test
  void personalAndLocalEvidenceRemainsStoredWithoutConsumingPlatformTokens() {
    insert(organizationA, AT, "fake", "GLOBAL", 11, 12, "0.10", "OK");
    insert(organizationA, AT, "fake", "USER", 900, 800, "8", "OK");
    insert(organizationA, AT, " ONNX-LOCAL ", "GLOBAL", 600, 700, "0", "VALID");

    assertThat(usage()).singleElement().satisfies(result -> {
      assertThat(result.calls()).isEqualTo(1);
      assertThat(result.tokens()).isEqualTo(23);
    });
    assertThat(jdbc.queryForObject("select count(*) from llm.ai_call_log where organization_id = ?",
        Long.class, organizationA)).isEqualTo(3);
  }

  private GatewayBudget budget() {
    return new GatewayBudget(new GatewayBudgetProperties(), organizationScope, policies);
  }

  private void save(UUID organization, long calls, long tokens, String cost) {
    in(organization, () -> policies.savePolicy(new BudgetPolicyChange(TUTOR.name(),
        new BudgetPolicyLimits(calls, tokens, new BigDecimal(cost)),
        new BudgetPolicyChangeAudit(TEACHER, "Política sintética de prueba"),
        new BudgetPolicyTrace("it-tutor-policy", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01"))));
  }

  private List<AiDailyUsage> usage() {
    return callLog.successfulUsageSince(START).stream()
        .filter(row -> organizationA.equals(row.organizationId()) || organizationB.equals(row.organizationId()))
        .toList();
  }

  private void insert(UUID organization, Instant occurredAt, String provider, String credentialScope,
      Integer input, Integer output, String cost, String outcome) {
    jdbc.update(INSERT, organization, Timestamp.from(occurredAt), provider, credentialScope,
        input, output, new BigDecimal(cost), outcome);
  }

  private void in(UUID organization, Runnable body) {
    try (var binding = organizationScope.bindOrganization(organization)) {
      body.run();
    }
  }

  private <T> T in(UUID organization, Supplier<T> body) {
    try (var binding = organizationScope.bindOrganization(organization)) {
      return body.get();
    }
  }
}
