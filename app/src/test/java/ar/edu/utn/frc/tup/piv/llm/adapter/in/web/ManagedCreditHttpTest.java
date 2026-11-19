package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.p4.authz.AuthzProperties;
import ar.edu.utn.frc.tup.p4.authz.PermissionSnapshot;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CreditEconomyAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CheckpointRejectedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditProvenancePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ManagedCreditPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.ManagedRolloutEligibility;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.GatewayEconomicSettings;
import ar.edu.utn.frc.tup.piv.llm.configuration.CreditBalanceSettings;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import ar.edu.utn.frc.tup.piv.llm.configuration.IndividualBudgetSettings;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class ManagedCreditHttpTest {
  private static final String TRACE = "00-11111111111111111111111111111111-1111111111111111-01";
  private final UUID user = UUID.randomUUID();
  private final UUID tenant = UUID.randomUUID();
  private final UUID course = UUID.randomUUID();
  private final UUID key = UUID.randomUUID();
  private final OrganizationScopeContext organizations = new OrganizationScopeContext();
  private final ManagedCreditPort managed = mock(ManagedCreditPort.class);
  private final IndividualBudgetSettings settings = mock(IndividualBudgetSettings.class);
  private final CreditProvenancePort provenance = mock(CreditProvenancePort.class);
  private Set<String> grants = Set.of("llm.budget-admin.write");
  private static final CreditBalanceSettings LEDGER = new CreditBalanceSettings(CreditBalanceSettings.BalanceMode.LEDGER);
  private static final CreditBalanceSettings COSMETIC = new CreditBalanceSettings(CreditBalanceSettings.BalanceMode.COSMETIC);
  private CreditEconomyAuthorization guardian;
  private MockMvc mvc;

  @BeforeEach
  void setup() {
    var props = new AuthzProperties();
    props.setMode(AuthzProperties.Mode.ON);
    var guard = new CreditEconomyAuthorization(id -> new PermissionSnapshot(id, tenant, 1, grants),
        props, organizations, id -> id.equals(course) ? Optional.of(tenant) : Optional.empty(), mock(CourseMembershipPort.class));
    guardian = guard;
    var gateway = mock(GatewayEconomicSettings.class);
    when(gateway.enabled(ModelFunction.TUTOR)).thenReturn(true);
    when(gateway.protection()).thenReturn(true);
    when(settings.enforces(course)).thenReturn(true);
    mvc = build(gateway, LEDGER, Set.of());
  }

  private MockMvc build(GatewayEconomicSettings gateway, CreditBalanceSettings balance, Set<UUID> excluded) {
    return MockMvcBuilders.standaloneSetup(new ManagedCreditController(guardian, provenance, managed,
        new ManagedRolloutEligibility(settings, gateway, balance, excluded)))
        .setControllerAdvice(new CreditEconomyAdvice(), new ApiExceptionHandler()).build();
  }

  @Test
  void cosmeticCreditsMakeTheCohortEligibleWithoutEnforceOrCharging() throws Exception {
    authenticate("ADMIN");
    when(settings.enforces(course)).thenReturn(false);
    var off = mock(GatewayEconomicSettings.class);
    mvc = build(off, COSMETIC, Set.of());
    when(managed.readiness(any())).thenReturn(new ManagedCreditPort.Readiness("TRACKING", 1, true, true, true));
    UUID command = UUID.randomUUID();
    when(managed.activate(any())).thenReturn(command);
    try (var ignored = organizations.bindOrganization(tenant)) {
      mvc.perform(readiness(tenant)).andExpect(status().isOk()).andExpect(jsonPath("$.configured").value(true));
      mvc.perform(activation(tenant)).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(command.toString()));
    }
  }

  @Test
  void cosmeticCreditsStillRespectTheExcludedCohorts() throws Exception {
    authenticate("ADMIN");
    mvc = build(mock(GatewayEconomicSettings.class), COSMETIC, Set.of(course));
    when(managed.readiness(any())).thenReturn(new ManagedCreditPort.Readiness("TRACKING", 1, true, true, true));
    try (var ignored = organizations.bindOrganization(tenant)) {
      mvc.perform(readiness(tenant)).andExpect(status().isOk()).andExpect(jsonPath("$.configured").value(false));
      mvc.perform(activation(tenant)).andExpect(status().isConflict());
    }
    verify(managed, org.mockito.Mockito.never()).activate(any());
  }

  @Test
  void ledgerCreditsWithoutChargingKeepTheCohortIneligible() throws Exception {
    authenticate("ADMIN");
    mvc = build(mock(GatewayEconomicSettings.class), LEDGER, Set.of());
    when(managed.readiness(any())).thenReturn(new ManagedCreditPort.Readiness("TRACKING", 1, true, true, true));
    try (var ignored = organizations.bindOrganization(tenant)) {
      mvc.perform(readiness(tenant)).andExpect(status().isOk()).andExpect(jsonPath("$.configured").value(false));
      mvc.perform(activation(tenant)).andExpect(status().isConflict());
    }
    verify(managed, org.mockito.Mockito.never()).activate(any());
  }

  private MockHttpServletRequestBuilder readiness(UUID organization) {
    return get("/api/llm/v2/credits/courses/" + course + "/economy/activation")
        .header("X-Principal-Type", "user").header("X-User-Id", user).header("X-Organization-Id", organization)
        .header("X-Request-Id", "request-http").header("traceparent", TRACE);
  }

  @AfterEach
  void clear() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void administratorSubmitsCorrelatedCheckpointAndTransition() throws Exception {
    authenticate("ADMIN");
    UUID command = UUID.randomUUID();
    when(managed.activate(any())).thenReturn(command);
    try (var ignored = organizations.bindOrganization(tenant)) {
      mvc.perform(activation(tenant)).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(command.toString()));
    }
    var captured = ArgumentCaptor.forClass(ManagedCreditPort.Activation.class);
    verify(managed).activate(captured.capture());
    var request = captured.getValue();
    assertThat(request.checkpoint()).isEqualTo("checkpoint");
    assertThat(request.context().key()).isEqualTo(key);
    assertThat(request.context().actor()).isEqualTo(user);
    assertThat(request.context().checkpoint().traceparent()).isEqualTo(TRACE);
    assertThat(request.context().checkpoint().scope()).isEqualTo(new CreditProvenancePort.Scope(tenant, course));
  }

  @Test
  void effectiveGrantAdminRoleTenantAndRuntimeWritersAreRequired() throws Exception {
    try (var ignored = organizations.bindOrganization(tenant)) {
      authenticate("PROFESSOR");
      mvc.perform(activation(tenant)).andExpect(status().isForbidden());
      authenticate("ADMIN");
      grants = Set.of("llm.budget.read");
      mvc.perform(activation(tenant)).andExpect(status().isForbidden());
      grants = Set.of("llm.budget-admin.write");
      when(settings.enforces(course)).thenReturn(false);
      mvc.perform(activation(tenant)).andExpect(status().isConflict());
    }
    UUID foreign = UUID.randomUUID();
    try (var ignored = organizations.bindOrganization(foreign)) {
      mvc.perform(activation(foreign)).andExpect(status().isNotFound());
    }
    verifyNoInteractions(managed);
  }

  @Test
  void checkpointPreconditionsAnswerNamedConflictsInsteadOfAnInternalError() throws Exception {
    authenticate("ADMIN");
    try (var ignored = organizations.bindOrganization(tenant)) {
      org.mockito.Mockito.doThrow(new CheckpointRejectedException(CheckpointRejectedException.Reason.REFERENCE_CONFLICT))
          .doThrow(new CheckpointRejectedException(CheckpointRejectedException.Reason.ORGANIZATION_UNVERIFIED))
          .doThrow(new org.springframework.dao.DataIntegrityViolationException("private",
              new java.sql.SQLException("checkpoint identity conflict", "23514")))
          .doNothing().when(provenance).checkpoint(any());
      mvc.perform(checkpoint(tenant)).andExpect(status().isConflict())
          .andExpect(jsonPath("$.code").value("credit_checkpoint_conflict"));
      mvc.perform(checkpoint(tenant)).andExpect(status().isConflict())
          .andExpect(jsonPath("$.code").value("credit_checkpoint_organization_unverified"));
      // Un 23514 que el adapter no reclasificó es una invariante rota: 500.
      mvc.perform(checkpoint(tenant)).andExpect(status().isInternalServerError())
          .andExpect(jsonPath("$.code").value("credit_internal_error"));
      mvc.perform(checkpoint(tenant)).andExpect(status().isOk()).andExpect(jsonPath("$.reference").value("cut-1"));
    }
    var captured = ArgumentCaptor.forClass(CreditProvenancePort.Checkpoint.class);
    verify(provenance, org.mockito.Mockito.times(4)).checkpoint(captured.capture());
    assertThat(captured.getValue().scope()).isEqualTo(new CreditProvenancePort.Scope(tenant, course));
    assertThat(captured.getValue().traceparent()).isEqualTo(TRACE);
  }

  private MockHttpServletRequestBuilder checkpoint(UUID organization) {
    return post("/api/llm/v2/credits/courses/" + course + "/economy/checkpoint")
        .header("X-Principal-Type", "user").header("X-User-Id", user).header("X-Organization-Id", organization)
        .header("X-Request-Id", "request-http").header("traceparent", TRACE)
        .contentType(MediaType.APPLICATION_JSON).content("{\"reference\":\"cut-1\"}");
  }

  private void authenticate(String role) {
    var auth = UsernamePasswordAuthenticationToken.authenticated(user.toString(), null, List.of());
    auth.setDetails(new GatewayCallerDetails(user.toString(), "request-http", TRACE, Set.of(role)));
    SecurityContextHolder.getContext().setAuthentication(auth);
  }

  private MockHttpServletRequestBuilder activation(UUID organization) {
    return post("/api/llm/v2/credits/courses/" + course + "/economy/activation")
        .header("Idempotency-Key", key).header("X-Principal-Type", "user").header("X-User-Id", user)
        .header("X-Organization-Id", organization).header("X-Request-Id", "request-http").header("traceparent", TRACE)
        .contentType(MediaType.APPLICATION_JSON).content("""
            {"checkpoint_reference":"checkpoint","transition_reference":"rollout","compatibility_reference":"writer",
             "reason":"activate pilot","version":1}
            """);
  }
}
