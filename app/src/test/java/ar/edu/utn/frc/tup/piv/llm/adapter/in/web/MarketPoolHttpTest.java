package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.p4.authz.AuthzProperties;
import ar.edu.utn.frc.tup.p4.authz.PermissionSnapshot;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CreditEconomyAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingRequestPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketCapacityPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelCommands.PoolView;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketPoolProvisioningService;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketPoolReplenishmentService;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** Teacher pool provisioning at the HTTP boundary, with real fresh permissions. */
class MarketPoolHttpTest {
  private static final String TRACE = "00-11111111111111111111111111111111-1111111111111111-01";
  private final UUID user = UUID.randomUUID();
  private final UUID organization = UUID.randomUUID();
  private final UUID course = UUID.randomUUID();
  private final UUID pool = UUID.randomUUID();
  private final UUID key = UUID.randomUUID();
  private final AtomicReference<Set<String>> grants = new AtomicReference<>(Set.of("llm.budget.write"));
  private final OrganizationScopeContext organizations = new OrganizationScopeContext();
  private final AuthzProperties properties = new AuthzProperties();
  private final MarketPoolProvisioningService service = mock(MarketPoolProvisioningService.class);
  private final CourseMembershipPort memberships = mock(CourseMembershipPort.class);
  private MockMvc mvc;

  @BeforeEach
  void prepare() {
    properties.setMode(AuthzProperties.Mode.ON);
    var guard = new CreditEconomyAuthorization(id -> new PermissionSnapshot(id, organization, 1, grants.get()),
        properties, organizations, id -> id.equals(course) ? Optional.of(organization) : Optional.empty(), memberships);
    var authentication = UsernamePasswordAuthenticationToken.authenticated(user.toString(), null, List.of());
    authentication.setDetails(new GatewayCallerDetails(user.toString(), "request-http", TRACE, Set.of("PROFESSOR")));
    SecurityContextHolder.getContext().setAuthentication(authentication);
    when(memberships.membership(any(), any(), any()))
        .thenReturn(new CourseMembershipPort.Membership("PROFESSOR", "ACTIVE", true, true));
    mvc = MockMvcBuilders.standaloneSetup(new MarketPoolController(guard, service, mock(MarketPoolReplenishmentService.class)))
        .setControllerAdvice(new CreditEconomyAdvice(), new ApiExceptionHandler()).build();
  }

  @AfterEach
  void clear() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void teacherProvisionsThePoolOfTheOfferWithTheCourseAndAuthorAsContext() throws Exception {
    when(service.provision(any(), eq("42"), eq(5000L), eq(6L))).thenReturn(new PoolView(pool, "OPEN", 2,
        new MarketCapacityPort.CapAmounts(new BigDecimal("0.30"), new BigDecimal("0.30"), BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO), 5000, null));
    try (var ignored = organizations.bindOrganization(organization)) {
      mvc.perform(provision(course, "{\"offer_id\":\"42\",\"package_credits\":5000,\"packages\":6}"))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.capacity_pool_id").value(pool.toString()))
          .andExpect(jsonPath("$.offer_id").value("42"))
          .andExpect(jsonPath("$.state").value("OPEN"))
          .andExpect(jsonPath("$.package_credits").value(5000))
          .andExpect(jsonPath("$.packages_available").value(6));
    }
    var context = ArgumentCaptor.forClass(FundingRequestPort.Context.class);
    verify(service).provision(context.capture(), eq("42"), eq(5000L), eq(6L));
    assertThat(context.getValue().key()).isEqualTo(key);
    assertThat(context.getValue().actor()).isEqualTo(user);
    assertThat(context.getValue().checkpoint().scope().courseCohortId()).isEqualTo(course);
    assertThat(context.getValue().checkpoint().scope().organizationId()).isEqualTo(organization);
    assertThat(context.getValue().checkpoint().evidenceReference()).isEqualTo("market-offer:42");
  }

  @Test
  void withoutBudgetPermissionOrWritableMembershipNothingIsProvisioned() throws Exception {
    try (var ignored = organizations.bindOrganization(organization)) {
      grants.set(Set.of("llm.budget.read"));
      mvc.perform(provision(course, valid())).andExpect(status().isForbidden());
      grants.set(Set.of("llm.budget.write"));
      when(memberships.membership(any(), any(), any()))
          .thenReturn(new CourseMembershipPort.Membership("PROFESSOR_READ_ONLY", "ACTIVE", true, false));
      mvc.perform(provision(course, valid())).andExpect(status().isForbidden());
      mvc.perform(provision(UUID.randomUUID(), valid())).andExpect(status().isNotFound());
    }
    verifyNoInteractions(service);
  }

  @Test
  void unexpectedProvisionFailureReturnsSafeProblemDetail() throws Exception {
    var guard = new CreditEconomyAuthorization(id -> new PermissionSnapshot(id, organization, 1, grants.get()),
        properties, organizations, id -> id.equals(course) ? Optional.of(organization) : Optional.empty(), memberships);
    var resolver = new UnexpectedErrorResolver(Jackson2ObjectMapperBuilder.json().build());
    mvc = MockMvcBuilders.standaloneSetup(new MarketPoolController(guard, service, mock(MarketPoolReplenishmentService.class)))
        .setHandlerExceptionResolvers(resolver).build();
    doThrow(new RuntimeException("internal provision secret"))
        .when(service).provision(any(), any(), anyLong(), anyLong());
    try (var ignored = organizations.bindOrganization(organization)) {
      var result = mvc.perform(provision(course, valid()))
          .andExpect(status().isInternalServerError())
          .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
          .andExpect(jsonPath("$.status").value(500))
          .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
          .andReturn();
      assertThat(result.getResponse().getContentAsString())
          .doesNotContain("internal provision secret", "RuntimeException", "stackTrace", "stacktrace");
    }
  }

  @Test
  void invalidRequestsAndRejectedCommandsAreProblemDetails() throws Exception {
    try (var ignored = organizations.bindOrganization(organization)) {
      mvc.perform(provision(course, "{\"package_credits\":5000,\"packages\":6}")).andExpect(status().isBadRequest());
      mvc.perform(provision(course, "{\"offer_id\":\"42\",\"package_credits\":-1,\"packages\":6}"))
          .andExpect(status().isBadRequest());
      doThrow(new IllegalArgumentException("offer")).when(service).provision(any(), any(), anyLong(), anyLong());
      mvc.perform(provision(course, valid())).andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.code").value("credit_request_invalid"));
      doThrow(new IllegalStateException("capacity")).when(service).provision(any(), any(), anyLong(), anyLong());
      mvc.perform(provision(course, valid())).andExpect(status().isConflict())
          .andExpect(jsonPath("$.code").value("credit_state_conflict"));
    }
  }

  private static String valid() {
    return "{\"offer_id\":\"42\",\"package_credits\":5000,\"packages\":6,\"evidence\":\"pool for the token offer\"}";
  }

  private MockHttpServletRequestBuilder provision(UUID target, String body) {
    return post("/api/llm/v2/credits/courses/" + target + "/market/pools")
        .header("Idempotency-Key", key).header("X-Principal-Type", "user").header("X-User-Id", user)
        .header("X-Organization-Id", organization).header("X-Request-Id", "request-http").header("traceparent", TRACE)
        .contentType(MediaType.APPLICATION_JSON).content(body);
  }
}
