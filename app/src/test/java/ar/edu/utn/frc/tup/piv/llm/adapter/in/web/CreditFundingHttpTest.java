package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.p4.authz.AuthzProperties;
import ar.edu.utn.frc.tup.p4.authz.DecisionLogger;
import ar.edu.utn.frc.tup.p4.authz.LegacyAuthorization;
import ar.edu.utn.frc.tup.p4.authz.PermissionCache;
import ar.edu.utn.frc.tup.p4.authz.PermissionEvaluator;
import ar.edu.utn.frc.tup.p4.authz.PermissionSnapshot;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CreditEconomyAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingRequestRejectedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingRequestRejectedException.Reason;
import ar.edu.utn.frc.tup.piv.llm.application.service.CreditFundingService;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** Real fresh permission evaluation at the HTTP boundary. */
class CreditFundingHttpTest {
  private final UUID user = UUID.randomUUID();
  private final UUID organization = UUID.randomUUID();
  private final UUID course = UUID.randomUUID();
  private final AtomicReference<Set<String>> grants = new AtomicReference<>(Set.of("llm.funding-admin.write", "llm.budget-admin.write"));
  private boolean permissionsAvailable = true;
  private final OrganizationScopeContext organizations = new OrganizationScopeContext();
  private final AuthzProperties properties = new AuthzProperties();
  private final CreditFundingService service = mock(CreditFundingService.class);
  private final CourseMembershipPort memberships = mock(CourseMembershipPort.class);
  private MockMvc mvc;

  @BeforeEach
  void prepare() {
    properties.setMode(AuthzProperties.Mode.ON);
    var cache = new PermissionCache(id -> new PermissionSnapshot(id, organization, 1, grants.get()),
        Clock.systemUTC(), properties.getCache());
    var guard = new CreditEconomyAuthorization(id -> {
      if (!permissionsAvailable) {
        throw new ar.edu.utn.frc.tup.p4.authz.UsersUnavailableException();
      }
      return new PermissionSnapshot(id, organization, 1, grants.get());
    }, properties, organizations,
        id -> id.equals(course) ? Optional.of(organization) : Optional.empty(), memberships);
    var authentication = UsernamePasswordAuthenticationToken.authenticated(user.toString(), null, List.of());
    authentication.setDetails(new GatewayCallerDetails(user.toString(), "request-http",
        "00-11111111111111111111111111111111-1111111111111111-01", Set.of("ADMIN")));
    SecurityContextHolder.getContext().setAuthentication(authentication);
    mvc = MockMvcBuilders.standaloneSetup(new CreditFundingController(guard, service))
        .setControllerAdvice(new CreditEconomyAdvice(), new ApiExceptionHandler()).build();
  }

  @Test
  void unavailablePermissionSourceDoesNotReuseAPreviousGrant() throws Exception {
    when(service.contribute(any())).thenReturn(UUID.randomUUID());
    try (var ignored = organizations.bindOrganization(organization)) {
      mvc.perform(command(course)).andExpect(status().isOk());
      permissionsAvailable = false;
      mvc.perform(command(course)).andExpect(status().isServiceUnavailable());
    }
  }

  @Test
  void effectivePermissionCannotReplaceCoursesWritingAuthority() throws Exception {
    grants.set(Set.of("llm.budget.write", "llm.funding.request"));
    when(memberships.membership(any(), any(), any()))
        .thenReturn(new CourseMembershipPort.Membership("PROFESSOR_READ_ONLY", "ACTIVE", true, false));
    try (var ignored = organizations.bindOrganization(organization)) {
      mvc.perform(post("/api/llm/v2/credits/courses/" + course + "/funding/requests")
          .header("Idempotency-Key", UUID.randomUUID()).header("X-Principal-Type", "user")
          .header("X-User-Id", user).header("X-Organization-Id", organization)
          .header("X-Request-Id", "request-http").header("traceparent", "00-11111111111111111111111111111111-1111111111111111-01")
          .contentType(MediaType.APPLICATION_JSON).content("{\"credential\":\"" + UUID.randomUUID()
              + "\",\"amount_usd\":\"1.0000\",\"evidence\":\"request\"}"))
          .andExpect(status().isForbidden());
    }
    verifyNoInteractions(service);
  }

  @Test
  void rejectedFundingRequestTellsTheTeacherWhyWithoutNamingTheKey() throws Exception {
    grants.set(Set.of("llm.budget.write", "llm.funding.request"));
    when(memberships.membership(any(), any(), any()))
        .thenReturn(new CourseMembershipPort.Membership("PROFESSOR", "ACTIVE", true, true));
    UUID credential = UUID.randomUUID();
    var expected = new java.util.LinkedHashMap<RuntimeException, String>();
    expected.put(new FundingRequestRejectedException(Reason.CREDENTIAL_UNAVAILABLE), "credit_funding_credential_unavailable");
    expected.put(new FundingRequestRejectedException(Reason.LIMITS_REQUIRED), "credit_funding_limits_required");
    expected.put(new FundingRequestRejectedException(Reason.LIMIT_EXHAUSTED), "credit_funding_limit_exhausted");
    expected.put(new IllegalStateException("Cohort transition is not approved"), "credit_state_conflict");
    try (var ignored = organizations.bindOrganization(organization)) {
      for (var rejection : expected.entrySet()) {
        doThrow(rejection.getKey()).when(service).request(any(), any(), any());
        mvc.perform(fundingRequest(credential)).andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value(rejection.getValue()))
            .andExpect(jsonPath("$.request_id").value("request-http"))
            .andExpect(content().string(not(containsString(credential.toString()))));
      }
      doThrow(new java.util.NoSuchElementException("Unknown personal credential")).when(service).request(any(), any(), any());
      mvc.perform(fundingRequest(credential)).andExpect(status().isNotFound())
          .andExpect(jsonPath("$.code").value("credit_resource_not_found"));
    }
  }

  @Test
  void acceptedFundingRequestOnlyReturnsThePendingSource() throws Exception {
    grants.set(Set.of("llm.budget.write", "llm.funding.request"));
    when(memberships.membership(any(), any(), any()))
        .thenReturn(new CourseMembershipPort.Membership("PROFESSOR", "ACTIVE", true, true));
    UUID pending = UUID.randomUUID();
    when(service.request(any(), any(), any())).thenReturn(pending);
    try (var ignored = organizations.bindOrganization(organization)) {
      mvc.perform(fundingRequest(UUID.randomUUID())).andExpect(status().isOk())
          .andExpect(jsonPath("$.id").value(pending.toString()));
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"-1.0000", "invalid", "0.00001", "100000000"})
  void invalidFundingAmountReturnsACorrelatedBadRequest(String amount) throws Exception {
    grants.set(Set.of("llm.budget.write", "llm.funding.request"));
    when(memberships.membership(any(), any(), any()))
        .thenReturn(new CourseMembershipPort.Membership("PROFESSOR", "ACTIVE", true, true));
    UUID credential = UUID.randomUUID();
    try (var ignored = organizations.bindOrganization(organization)) {
      mvc.perform(fundingRequest(credential).content("""
          {"credential":"%s","amount_usd":"%s","evidence":"request"}
          """.formatted(credential, amount)))
          .andExpect(status().isBadRequest())
          .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
          .andExpect(jsonPath("$.code").value("credit_request_invalid"))
          .andExpect(jsonPath("$.request_id").value("request-http"))
          .andExpect(jsonPath("$.traceparent").value("00-11111111111111111111111111111111-1111111111111111-01"));
    }
    verifyNoInteractions(service);
  }

  @AfterEach
  void clear() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void successfulContributionThenRevocationUsesFreshPermissions() throws Exception {
    UUID result = UUID.randomUUID();
    when(service.contribute(any())).thenReturn(result);
    try (var ignored = organizations.bindOrganization(organization)) {
      mvc.perform(command(course)).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(result.toString()));
      grants.set(Set.of("llm.funding-admin.write"));
      mvc.perform(command(course)).andExpect(status().isForbidden());
      grants.set(Set.of());
      mvc.perform(command(course)).andExpect(status().isForbidden());
    }
  }

  @Test
  void freezingCannotSmuggleACredentialReplacement() throws Exception {
    grants.set(Set.of("llm.funding-backing.write", "llm.budget-admin.write"));
    try (var ignored = organizations.bindOrganization(organization)) {
      mvc.perform(post("/api/llm/v2/credits/courses/" + course + "/funding/backing")
          .header("Idempotency-Key", UUID.randomUUID()).header("X-Principal-Type", "user")
          .header("X-User-Id", user).header("X-Organization-Id", organization)
          .header("X-Request-Id", "request-http").header("traceparent", "00-11111111111111111111111111111111-1111111111111111-01")
          .contentType(MediaType.APPLICATION_JSON).content("{\"source\":\"" + UUID.randomUUID()
              + "\",\"state\":\"FROZEN\",\"credential\":\"" + UUID.randomUUID()
              + "\",\"source_version\":1,\"cohort_version\":1,\"evidence\":\"freeze\"}"))
          .andExpect(status().isBadRequest());
    }
    verifyNoInteractions(service);
  }

  @Test
  void legacyAdminRoleCannotReplacePermissionOrEnforcedConfiguration() throws Exception {
    grants.set(Set.of());
    try (var ignored = organizations.bindOrganization(organization)) {
      mvc.perform(command(course)).andExpect(status().isForbidden());
      properties.setMode(AuthzProperties.Mode.OFF);
      mvc.perform(command(course)).andExpect(status().isForbidden());
    }
    verifyNoInteractions(service);
  }

  @Test
  void anotherCourseOrOrganizationCannotReachFinancialCommand() throws Exception {
    try (var ignored = organizations.bindOrganization(organization)) {
      mvc.perform(command(UUID.randomUUID())).andExpect(status().isNotFound());
    }
    try (var ignored = organizations.bindOrganization(UUID.randomUUID())) {
      mvc.perform(command(course)).andExpect(status().isNotFound());
    }
    verifyNoInteractions(service);
  }

  @Test
  void autonomousServiceCannotBorrowHumanPermission() throws Exception {
    SecurityContextHolder.getContext().setAuthentication(
        UsernamePasswordAuthenticationToken.authenticated("unagreed-market-service", null, List.of()));
    try (var ignored = organizations.bindOrganization(organization)) {
      mvc.perform(command(course).header("X-Principal-Type", "service")).andExpect(status().isForbidden());
    }
    verifyNoInteractions(service);
  }

  @Test
  void excludedServiceIdentityCannotUseTheStartersHumanPermissionBypass() throws Exception {
    try (var ignored = organizations.bindOrganization(organization)) {
      mvc.perform(command(course).with(request -> {
        request.removeHeader("X-Principal-Type");
        request.addHeader("X-Principal-Type", "service");
        request.addHeader("X-Service-Id", user.toString());
        return request;
      })).andExpect(status().isForbidden());
    }
    verifyNoInteractions(service);
  }

  @Test
  void missingTraceCannotProduceAnUncorrelatedFinancialCommand() throws Exception {
    try (var ignored = organizations.bindOrganization(organization)) {
      mvc.perform(command(course).with(request -> {
        request.removeHeader("traceparent");
        return request;
      })).andExpect(status().isBadRequest());
    }
    verifyNoInteractions(service);
  }

  @Test
  void omittedExpectedVersionIsAValidationErrorNotAVersionConflict() throws Exception {
    try (var ignored = organizations.bindOrganization(organization)) {
      mvc.perform(command(course).content("{\"amount_usd\":\"1.0000\",\"evidence\":\"approved-economic-reference\"}"))
          .andExpect(status().isBadRequest());
      mvc.perform(command(course).content("{\"amount_usd\":\"1.0000\",\"version\":-1,\"evidence\":\"approved\"}"))
          .andExpect(status().isBadRequest());
    }
    verifyNoInteractions(service);
  }

  @Test
  void persistenceFailureIsCorrelatedAndNeverExposesSqlOrSecrets() throws Exception {
    when(service.contribute(any())).thenThrow(new DataAccessResourceFailureException("private-vault-reference SQL"));
    try (var ignored = organizations.bindOrganization(organization)) {
      mvc.perform(command(course)).andExpect(status().isServiceUnavailable())
          .andExpect(jsonPath("$.code").value("credit_store_unavailable"))
          .andExpect(jsonPath("$.request_id").value("request-http"));
    }
  }

  private MockHttpServletRequestBuilder fundingRequest(UUID credential) {
    return post("/api/llm/v2/credits/courses/" + course + "/funding/requests")
        .header("Idempotency-Key", UUID.randomUUID()).header("X-Principal-Type", "user")
        .header("X-User-Id", user).header("X-Organization-Id", organization).header("X-Request-Id", "request-http")
        .header("traceparent", "00-11111111111111111111111111111111-1111111111111111-01")
        .contentType(MediaType.APPLICATION_JSON)
        .content("{\"credential\":\"" + credential + "\",\"amount_usd\":\"1.0000\",\"evidence\":\"request\"}");
  }

  private MockHttpServletRequestBuilder command(UUID target) {
    return post("/api/llm/v2/credits/courses/" + target + "/funding/admin-contribution")
        .header("Idempotency-Key", UUID.randomUUID()).header("X-Principal-Type", "user")
        .header("X-User-Id", user).header("X-Organization-Id", organization).header("X-Request-Id", "request-http").header("traceparent", "00-11111111111111111111111111111111-1111111111111111-01")
        .contentType(MediaType.APPLICATION_JSON)
        .content("{\"amount_usd\":\"1.0000\",\"version\":1,\"evidence\":\"approved-economic-reference\"}");
  }
}
