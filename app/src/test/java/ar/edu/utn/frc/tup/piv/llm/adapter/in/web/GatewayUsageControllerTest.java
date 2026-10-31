package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudget;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.math.BigDecimal;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class GatewayUsageControllerTest {

  private final GatewayUsageLog usageLog = new GatewayUsageLog();
  private final GatewayBudget budget = new GatewayBudget();
  private final GoldenSetAuthorization authorization = mock(GoldenSetAuthorization.class);
  private final GatewayBudgetPort repository = mock(GatewayBudgetPort.class);
  private final GatewayUsageController controller =
      new GatewayUsageController(usageLog, budget, authorization, repository);
  private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());

  @Test
  void usageSerializesWithSnakeCaseKeys() throws Exception {
    authorize();
    recordOneCall();

    JsonNode json = mapper.valueToTree(controller.usage());

    assertThat(fieldNames(json)).containsExactlyInAnyOrder("by_function", "budgets");
    assertThat(json.has("byFunction")).isFalse();

    JsonNode summary = json.path("by_function").get(0);
    assertThat(fieldNames(summary)).containsExactlyInAnyOrder(
        "function", "calls", "errors", "input_tokens", "output_tokens", "cost_usd", "avg_latency_ms");

    JsonNode snapshot = json.path("budgets").get(0);
    assertThat(fieldNames(snapshot)).containsExactlyInAnyOrder(
        "function", "period", "calls", "cost_usd", "limit");
    assertThat(fieldNames(snapshot.path("limit")))
        .containsExactlyInAnyOrder("max_calls", "max_cost_usd");
  }

  @Test
  void callsSerializesWithSnakeCaseKeys() throws Exception {
    authorize();
    recordOneCall();

    JsonNode json = mapper.valueToTree(controller.calls(50));

    assertThat(fieldNames(json.get(0))).containsExactlyInAnyOrder(
        "at", "function", "provider", "model", "latency_ms", "outcome",
        "input_tokens", "output_tokens", "cost_usd", "attempts");
    assertThat(fieldNames(json.get(0))).doesNotContain("latencyMs", "inputTokens", "outputTokens", "costUsd");
  }

  @Test
  void policyUpdateRequiresHumanAdminAndPersistsReasonWithTraceHeaders() {
    UUID actor = UUID.randomUUID();
    UUID policy = UUID.randomUUID();
    when(authorization.requireHumanAdmin()).thenReturn(CallerIdentity.ofUser(actor, "request-1", null));
    var limits = new GatewayBudgetPort.BudgetPolicyLimits(1000L, 2_000_000L, new BigDecimal("20.00"));
    var saved = new GatewayBudgetPort.BudgetPolicyVersion(policy, "EVALUATOR", "UTC_DAY", limits,
        new GatewayBudgetPort.BudgetPolicyDates(Instant.parse("2026-10-13T00:00:00Z"), null),
        new GatewayBudgetPort.BudgetPolicyAudit(actor, "approved cap"));
    var change = new GatewayBudgetPort.BudgetPolicyChange("EVALUATOR", limits,
        new GatewayBudgetPort.BudgetPolicyChangeAudit(actor, "approved cap"),
        new GatewayBudgetPort.BudgetPolicyTrace("request-1",
            "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01"));
    when(repository.savePolicy(change))
        .thenReturn(saved);

    var response = controller.updatePolicy("EVALUATOR",
        new GatewayUsageController.UpdateBudgetPolicyRequest(1000L, 2_000_000L,
            new BigDecimal("20.00"), "approved cap"), "request-1",
        "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");

    assertThat(response.policyId()).isEqualTo(policy);
    assertThat(response.audit().reason()).isEqualTo("approved cap");
    JsonNode json = mapper.valueToTree(response);
    assertThat(fieldNames(json)).containsExactlyInAnyOrder("policy_id", "function_key", "period_kind",
        "max_calls", "max_tokens", "max_cost_usd", "effective_from", "effective_to",
        "changed_by_user_id", "reason");
    verify(authorization).requireHumanAdmin();
    verify(repository).savePolicy(change);
  }

  private void authorize() {
    when(authorization.require())
        .thenReturn(new CallerIdentity("admin-service", UUID.randomUUID(), null, null));
  }

  @Test
  void usageAndCallsPreserveM2mWithoutRequiringAHumanAdminRole() {
    var real = new GoldenSetAuthorization("backoffice-service", "llm.golden-set.manage", "llm:templates");
    var endpoints = new GatewayUsageController(usageLog, budget, real, repository);
    var token = org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated(
        "backoffice-service", null, List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority(
            "llm.golden-set.manage")));
    token.setDetails(new ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails(
        UUID.randomUUID().toString(), "synthetic", "trace", java.util.Set.of()));
    org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(token);
    try {
      recordOneCall();
      assertThat(endpoints.usage().byFunction()).isNotEmpty();
      assertThat(endpoints.calls(0)).hasSize(1);
      for (int i = 0; i < 210; i++) recordOneCall();
      assertThat(endpoints.calls(10000)).hasSize(200);
    } finally {
      org.springframework.security.core.context.SecurityContextHolder.clearContext();
    }
  }

  @Test
  void usageAndCallsStayServiceOnlyLikeDevelop() {
    var real = new GoldenSetAuthorization("backoffice-service", "llm.golden-set.manage", "llm:templates");
    var endpoints = new GatewayUsageController(usageLog, budget, real, repository);
    String user = UUID.randomUUID().toString();
    var token = org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated(
        user, null, List.of());
    token.setDetails(new ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails(
        user, "synthetic", "trace", java.util.Set.of("ADMIN")));
    org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(token);
    try {
      // El buffer del Gateway es de servicio, como en develop: un humano ADMIN no entra.
      assertThatThrownBy(() -> endpoints.usage()).isInstanceOf(CodedException.class);
      assertThatThrownBy(() -> endpoints.calls(10)).isInstanceOf(CodedException.class);
    } finally {
      org.springframework.security.core.context.SecurityContextHolder.clearContext();
    }
  }

  @Test
  void usageAndCallsAreDecidedByTheServiceScopeAlone() {
    var real = new GoldenSetAuthorization("backoffice-service", "llm.golden-set.manage", "llm:templates");
    var endpoints = new GatewayUsageController(usageLog, budget, real, repository);
    try {
      authenticateService("backoffice-service", "llm.golden-set.manage");
      assertThat(endpoints.usage().byFunction()).isNotNull();
      assertThat(endpoints.calls(10)).isNotNull();

      authenticateService("backoffice-service", "other.scope");
      assertThatThrownBy(() -> endpoints.usage()).isInstanceOf(CodedException.class);
      assertThatThrownBy(() -> endpoints.calls(10)).isInstanceOf(CodedException.class);

      authenticateService("practice-service", "llm.golden-set.manage");
      assertThatThrownBy(() -> endpoints.usage()).isInstanceOf(CodedException.class);
      assertThatThrownBy(() -> endpoints.calls(10)).isInstanceOf(CodedException.class);
    } finally {
      org.springframework.security.core.context.SecurityContextHolder.clearContext();
    }
  }

  private static void authenticateService(String service, String scope) {
    var token = org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated(
        service, null,
        List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority(scope)));
    token.setDetails(new ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails(
        UUID.randomUUID().toString(), "req-1", "trace", java.util.Set.of()));
    org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(token);
  }

  private void recordOneCall() {
    usageLog.record(
        new GatewayUsageLog.CallOutcome(
            new GatewayUsageLog.CallIdentity(ModelFunction.TUTOR, "groq", "llama"),
            new GatewayUsageLog.CallMetrics(10L, GatewayUsageLog.Outcome.OK, 5, 7, 1)));
  }

  private static List<String> fieldNames(JsonNode node) {
    List<String> names = new ArrayList<>();
    node.fieldNames().forEachRemaining(names::add);
    return names;
  }
}
