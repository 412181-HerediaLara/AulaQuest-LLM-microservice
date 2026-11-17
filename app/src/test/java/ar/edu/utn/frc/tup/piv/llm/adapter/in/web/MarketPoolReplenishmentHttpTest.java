package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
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
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketCapacityPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketChannelPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelException;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelException.Code;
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
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** Teacher pool reads and replenishment at the HTTP boundary, with real fresh
 * permissions and memberships; the use case is a mock. */
class MarketPoolReplenishmentHttpTest {
  private static final String TRACE = "00-11111111111111111111111111111111-1111111111111111-01";
  private final UUID user = UUID.randomUUID();
  private final UUID organization = UUID.randomUUID();
  private final UUID course = UUID.randomUUID();
  private final UUID pool = UUID.randomUUID();
  private final UUID key = UUID.randomUUID();
  private final AtomicReference<Set<String>> grants = new AtomicReference<>(Set.of("llm.budget.write", "llm.budget.read"));
  private final OrganizationScopeContext organizations = new OrganizationScopeContext();
  private final AuthzProperties properties = new AuthzProperties();
  private final MarketPoolReplenishmentService service = mock(MarketPoolReplenishmentService.class);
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
    mvc = MockMvcBuilders.standaloneSetup(new MarketPoolController(guard, mock(MarketPoolProvisioningService.class), service))
        .setControllerAdvice(new CreditEconomyAdvice(), new ApiExceptionHandler()).build();
  }

  @AfterEach
  void clear() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void teacherReplenishesTheSamePoolAndGetsTheNewVersionAndCapacity() throws Exception {
    UUID command = UUID.randomUUID();
    // After 10 deliveries and a replenishment of 10 x 20.000: 200.000 free credits again.
    when(service.replenish(any())).thenReturn(new MarketPoolReplenishmentService.Replenishment(
        new MarketCapacityPort.Replenished(command, pool, 4, new BigDecimal("2.0000")), 10, 20_000, "1234",
        listing("OPEN", 4, "2", "2", "0", "2")));
    try (var ignored = organizations.bindOrganization(organization)) {
      mvc.perform(replenish(course, "{\"offer_id\":\"1234\",\"additional_packages\":10,\"expected_version\":3}"))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.replenishment_id").value(command.toString()))
          .andExpect(jsonPath("$.capacity_pool_id").value(pool.toString()))
          .andExpect(jsonPath("$.offer_id").value("1234"))
          .andExpect(jsonPath("$.added_packages").value(10))
          .andExpect(jsonPath("$.added_credits").value(200_000))
          .andExpect(jsonPath("$.package_credits").value(20_000))
          .andExpect(jsonPath("$.resulting_version").value(4))
          .andExpect(jsonPath("$.pool.version").value(4))
          .andExpect(jsonPath("$.pool.available_credits").value(200_000))
          .andExpect(jsonPath("$.pool.delivered_credits").value(200_000))
          .andExpect(jsonPath("$.pool.packages_available").value(10))
          .andExpect(jsonPath("$.pool.replenishable").value(true));
    }
    var sent = ArgumentCaptor.forClass(MarketPoolReplenishmentService.Request.class);
    verify(service).replenish(sent.capture());
    var request = sent.getValue();
    assertThat(request.caller()).isEqualTo("llm-service");
    assertThat(request.pool()).isEqualTo(pool);
    assertThat(request.offer()).isEqualTo("1234");
    assertThat(request.packageCredits()).isNull();
    assertThat(request.additionalPackages()).isEqualTo(10);
    assertThat(request.expectedVersion()).isEqualTo(3);
    assertThat(request.context().actor()).isEqualTo(user);
    assertThat(request.context().key()).isEqualTo(key);
    assertThat(request.context().checkpoint().scope().courseCohortId()).isEqualTo(course);
    assertThat(request.context().checkpoint().scope().organizationId()).isEqualTo(organization);
    assertThat(request.context().checkpoint().evidenceReference()).isEqualTo("market-replenishment:1234");
    assertThat(request.context().checkpoint().traceparent()).isEqualTo(TRACE);
  }

  @Test
  void withoutWritePermissionOrWritableMembershipOrInAnotherOrganizationNothingIsReplenished() throws Exception {
    String body = "{\"offer_id\":\"1234\",\"additional_packages\":10,\"expected_version\":3}";
    try (var ignored = organizations.bindOrganization(organization)) {
      grants.set(Set.of("llm.budget.read"));
      mvc.perform(replenish(course, body)).andExpect(status().isForbidden());
      grants.set(Set.of("llm.budget.write"));
      when(memberships.membership(any(), any(), any()))
          .thenReturn(new CourseMembershipPort.Membership("PROFESSOR_READ_ONLY", "ACTIVE", true, false));
      mvc.perform(replenish(course, body)).andExpect(status().isForbidden());
      mvc.perform(replenish(UUID.randomUUID(), body)).andExpect(status().isNotFound());
    }
    try (var ignored = organizations.bindOrganization(UUID.randomUUID())) {
      mvc.perform(replenish(course, body)).andExpect(status().isNotFound());
    }
    verifyNoInteractions(service);
  }

  @Test
  void zeroNegativeFractionalOrMissingFieldsAreRejectedBeforeTheUseCase() throws Exception {
    try (var ignored = organizations.bindOrganization(organization)) {
      for (String body : List.of("{\"offer_id\":\"1234\",\"additional_packages\":0,\"expected_version\":3}",
          "{\"offer_id\":\"1234\",\"additional_packages\":-10,\"expected_version\":3}",
          "{\"offer_id\":\"1234\",\"additional_packages\":1.5,\"expected_version\":3}",
          "{\"offer_id\":\"1234\",\"additional_packages\":10}",
          "{\"additional_packages\":10,\"expected_version\":3}")) {
        mvc.perform(replenish(course, body)).andExpect(status().isBadRequest());
      }
    }
    verifyNoInteractions(service);
  }

  @Test
  void eachRejectionHasItsOwnStableCodeAndStatus() throws Exception {
    String body = "{\"offer_id\":\"1234\",\"additional_packages\":10,\"expected_version\":3}";
    var expected = List.of(new Expected(Code.CAPACITY_POOL_NOT_FOUND, 404), new Expected(Code.CONTEXT_NOT_FOUND, 404),
        new Expected(Code.CAPACITY_POOL_CLOSED, 409), new Expected(Code.CAPACITY_POOL_VERSION_CONFLICT, 409),
        new Expected(Code.INSUFFICIENT_COHORT_CAPACITY, 409), new Expected(Code.COHORT_CAPACITY_RESTRICTED, 409),
        new Expected(Code.PACKAGE_MISMATCH, 409), new Expected(Code.OFFER_MISMATCH, 409),
        new Expected(Code.PACKAGE_NOT_CONFIGURED, 409), new Expected(Code.IDEMPOTENCY_CONFLICT, 409),
        new Expected(Code.INVALID_REQUEST, 400));
    try (var ignored = organizations.bindOrganization(organization)) {
      for (var rejection : expected) {
        doThrow(new MarketChannelException(rejection.code())).when(service).replenish(any());
        mvc.perform(replenish(course, body)).andExpect(status().is(rejection.status()))
            .andExpect(jsonPath("$.code").value(rejection.code().name().toLowerCase(java.util.Locale.ROOT)))
            .andExpect(jsonPath("$.retryable").value(rejection.code().retryable()));
      }
    }
  }

  @Test
  void teachersAndReadOnlyTeachersReadPoolsWithBudgetReadAndOtherTenantsSeeNothing() throws Exception {
    when(service.pools(any(), eq(50), eq(0))).thenReturn(new MarketPoolReplenishmentService.Page(
        List.of(listing("OPEN", 3, "0", "0", "0", "2")), 1, 50, 0));
    when(service.pool(any(), eq(pool))).thenReturn(listing("CLOSING", 5, "0.4", "0", "0.4", "2"));
    try (var ignored = organizations.bindOrganization(organization)) {
      grants.set(Set.of("llm.budget.read"));
      when(memberships.membership(any(), any(), any()))
          .thenReturn(new CourseMembershipPort.Membership("PROFESSOR_READ_ONLY", "ACTIVE", true, false));
      mvc.perform(read(get("/api/llm/v2/credits/courses/" + course + "/market/pools")))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.total").value(1))
          .andExpect(jsonPath("$.limit").value(50))
          .andExpect(jsonPath("$.items[0].capacity_pool_id").value(pool.toString()))
          .andExpect(jsonPath("$.items[0].offer_id").value("1234"))
          .andExpect(jsonPath("$.items[0].available_credits").value(0))
          .andExpect(jsonPath("$.items[0].packages_available").value(0))
          .andExpect(jsonPath("$.items[0].replenishable").value(true));
      // CLOSING: committed capacity is still visible but nothing can be sold or replenished.
      mvc.perform(read(get("/api/llm/v2/credits/courses/" + course + "/market/pools/" + pool)))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.state").value("CLOSING"))
          .andExpect(jsonPath("$.version").value(5))
          .andExpect(jsonPath("$.allocated_credits").value(40_000))
          .andExpect(jsonPath("$.reserved_credits").value(40_000))
          .andExpect(jsonPath("$.replenishable").value(false));
      grants.set(Set.of("llm.budget.write"));
      mvc.perform(read(get("/api/llm/v2/credits/courses/" + course + "/market/pools"))).andExpect(status().isForbidden());
    }
    try (var ignored = organizations.bindOrganization(UUID.randomUUID())) {
      grants.set(Set.of("llm.budget.read"));
      mvc.perform(read(get("/api/llm/v2/credits/courses/" + course + "/market/pools"))).andExpect(status().isNotFound());
    }
  }

  private MarketChannelPort.PoolListing listing(String state, long version, String allocated, String available,
      String reserved, String delivered) {
    var amounts = new MarketCapacityPort.CapAmounts(new BigDecimal(allocated), new BigDecimal(available),
        new BigDecimal(reserved), BigDecimal.ZERO, new BigDecimal(delivered));
    return new MarketChannelPort.PoolListing(new MarketCapacityPort.CapSnapshot(pool, state, version, amounts), "1234",
        "DIRECT", 20_000L);
  }

  private MockHttpServletRequestBuilder replenish(UUID target, String body) {
    return read(post("/api/llm/v2/credits/courses/" + target + "/market/pools/" + pool + "/replenishments"))
        .header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON).content(body);
  }

  private MockHttpServletRequestBuilder read(MockHttpServletRequestBuilder request) {
    return request.header("X-Principal-Type", "user").header("X-User-Id", user)
        .header("X-Organization-Id", organization)
        .header("X-Request-Id", "request-http").header("traceparent", TRACE);
  }

  private record Expected(Code code, int status) { }
}
