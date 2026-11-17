package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.market;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.p4.authz.PermissionSnapshot;
import ar.edu.utn.frc.tup.p4.authz.UsersUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketCapacityPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketChannelPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelException;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelException.Code;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketPoolReplenishmentService;
import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** Mercado relays a teacher's replenishment: its own authority, the declared
 * teacher re-verified from Identity and Courses, and the shared use case. */
class MarketReplenishmentChannelControllerTest {
  private static final String ROUTE_BASE = "/api/llm/internal/v1/credit-market/pools/";
  private static final String TRACE = "00-11111111111111111111111111111111-1111111111111111-01";
  private static final String SERVICE = "market-service";
  private static final String POOL_AUTHORITY = "llm.credit-pool.manage";
  private static final String REPLENISH_AUTHORITY = "test.agreed.replenish";
  private final UUID organization = UUID.randomUUID();
  private final UUID cohort = UUID.randomUUID();
  private final UUID pool = UUID.randomUUID();
  private final UUID teacher = UUID.randomUUID();
  private final UUID replenishment = UUID.randomUUID();
  private final AtomicReference<PermissionSnapshot> identity = new AtomicReference<>();
  private final java.util.concurrent.atomic.AtomicBoolean usersDown = new java.util.concurrent.atomic.AtomicBoolean();
  private final CourseMembershipPort memberships = mock(CourseMembershipPort.class);
  private final MarketPoolReplenishmentService service = mock(MarketPoolReplenishmentService.class);
  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    identity.set(new PermissionSnapshot(teacher, organization, 1, Set.of("llm.budget.write")));
    when(memberships.membership(eq(cohort), eq(teacher), any()))
        .thenReturn(new CourseMembershipPort.Membership("PROFESSOR", "ACTIVE", true, true));
    mvc = mvc(REPLENISH_AUTHORITY);
    authenticate(SERVICE, REPLENISH_AUTHORITY);
  }

  @AfterEach
  void clear() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void mercadoRelaysTheVerifiedTeacherAndGetsTheSamePoolWithItsNewVersion() throws Exception {
    UUID command = UUID.randomUUID();
    when(service.replenish(any())).thenReturn(new MarketPoolReplenishmentService.Replenishment(
        new MarketCapacityPort.Replenished(command, pool, 4, new BigDecimal("4.0000")), 20, 20_000, "1234", listing()));
    mvc.perform(call(body(organization, "")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.contract_version").value("b8-candidate-2"))
        .andExpect(jsonPath("$.replenishment_id").value(replenishment.toString()))
        .andExpect(jsonPath("$.command_id").value(command.toString()))
        .andExpect(jsonPath("$.capacity_pool_id").value(pool.toString()))
        .andExpect(jsonPath("$.offer_id").value("1234"))
        .andExpect(jsonPath("$.added_packages").value(20))
        .andExpect(jsonPath("$.added_credits").value(400_000))
        .andExpect(jsonPath("$.package_credits").value(20_000))
        .andExpect(jsonPath("$.resulting_version").value(4))
        .andExpect(jsonPath("$.pool.state").value("OPEN"))
        .andExpect(jsonPath("$.pool.available_credits").value(400_000))
        .andExpect(jsonPath("$.pool.packages_available").value(20));
    var sent = ArgumentCaptor.forClass(MarketPoolReplenishmentService.Request.class);
    verify(service).replenish(sent.capture());
    var request = sent.getValue();
    // The decision is the teacher's; the service only namespaces the idempotency identity.
    assertThat(request.caller()).isEqualTo(SERVICE);
    assertThat(request.context().actor()).isEqualTo(teacher);
    assertThat(request.context().key()).isEqualTo(replenishment);
    assertThat(request.context().checkpoint().scope().organizationId()).isEqualTo(organization);
    assertThat(request.context().checkpoint().scope().courseCohortId()).isEqualTo(cohort);
    assertThat(request.context().checkpoint().evidenceReference()).isEqualTo("market-replenishment:" + replenishment);
    assertThat(request.packageCredits()).isEqualTo(20_000);
    assertThat(request.additionalPackages()).isEqualTo(20);
    assertThat(request.expectedVersion()).isEqualTo(3);
  }

  @Test
  void thePoolAuthorityAnEmptyAuthorityOrAHumanCallerNeverReplenish() throws Exception {
    authenticate(SERVICE, POOL_AUTHORITY);
    denied(call(body(organization, "")), "caller_not_authorized");
    authenticate(SERVICE, REPLENISH_AUTHORITY);
    mvc = mvc("");
    denied(call(body(organization, "")), "caller_not_authorized");
    mvc = mvc(REPLENISH_AUTHORITY);
    authenticate("other-service", REPLENISH_AUTHORITY);
    denied(call(body(organization, "")), "caller_not_authorized");
    authenticate(SERVICE, REPLENISH_AUTHORITY);
    denied(call(body(organization, "")).header("X-Delegated-User", teacher.toString()), "caller_not_authorized");
    denied(callAs("user", body(organization, "")), "caller_not_authorized");
    denied(call(body(UUID.randomUUID(), "")), "context_mismatch");
    verifyNoInteractions(service);
  }

  @Test
  void aDeclaredTeacherWithoutAuthorityInThatOrganizationAndCohortIsRejected() throws Exception {
    identity.set(new PermissionSnapshot(teacher, organization, 1, Set.of("llm.budget.read")));
    denied(call(body(organization, "")), "requester_not_authorized");
    identity.set(new PermissionSnapshot(teacher, UUID.randomUUID(), 1, Set.of("llm.budget.write")));
    denied(call(body(organization, "")), "requester_not_authorized");
    identity.set(null);
    denied(call(body(organization, "")), "requester_not_authorized");
    identity.set(new PermissionSnapshot(teacher, organization, 1, Set.of("llm.budget.write")));
    when(memberships.membership(eq(cohort), eq(teacher), any()))
        .thenReturn(new CourseMembershipPort.Membership("PROFESSOR_READ_ONLY", "ACTIVE", true, false));
    denied(call(body(organization, "")), "requester_not_authorized");
    when(memberships.membership(eq(cohort), eq(teacher), any())).thenReturn(null);
    denied(call(body(organization, "")), "requester_not_authorized");
    verifyNoInteractions(service);
  }

  @Test
  void aTeacherOutsideTheCohortIsDeniedAndAnUnreachableIdentityOrCoursesIsRetryable() throws Exception {
    // Courses answers 4xx for someone outside the cohort; the client turns it into FORBIDDEN.
    when(memberships.membership(eq(cohort), eq(teacher), any()))
        .thenThrow(new CodedException(CatalogCodes.FORBIDDEN, "El actor no pertenece a la cohorte"));
    denied(call(body(organization, "")), "requester_not_authorized");
    when(memberships.membership(eq(cohort), eq(teacher), any()))
        .thenThrow(new CodedException("COURSES_UNAVAILABLE", "Courses no responde"));
    mvc.perform(call(body(organization, ""))).andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("requester_unverifiable")).andExpect(jsonPath("$.retryable").value(true));
    usersDown.set(true);
    mvc.perform(call(body(organization, ""))).andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("requester_unverifiable")).andExpect(jsonPath("$.retryable").value(true));
    verifyNoInteractions(service);
  }

  @Test
  void incompleteBodiesAreInvalidAndUseCaseRejectionsKeepTheirCodes() throws Exception {
    for (String missing : List.of("cohort_id", "replenishment_id", "requested_by", "package_credits",
        "additional_packages", "expected_version")) {
      mvc.perform(call(body(organization, "").replaceFirst(",\"" + missing + "\":[^,}]+", "")))
          .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("invalid_request"));
    }
    mvc.perform(call(body(organization, "").replace("\"additional_packages\":20", "\"additional_packages\":2.5")))
        .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("invalid_request"));
    verifyNoInteractions(service);
    doThrow(new MarketChannelException(Code.INSUFFICIENT_COHORT_CAPACITY)).when(service).replenish(any());
    mvc.perform(call(body(organization, ""))).andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("insufficient_cohort_capacity")).andExpect(jsonPath("$.retryable").value(true));
    doThrow(new MarketChannelException(Code.CAPACITY_POOL_VERSION_CONFLICT)).when(service).replenish(any());
    mvc.perform(call(body(organization, ""))).andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("capacity_pool_version_conflict")).andExpect(jsonPath("$.retryable").value(false));
    doThrow(new IllegalStateException("internal detail")).when(service).replenish(any());
    mvc.perform(call(body(organization, ""))).andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.code").value("credit_market_internal_error"));
  }

  private MockMvc mvc(String replenishAuthority) {
    var authorization = new MarketChannelAuthorization(SERVICE, "llm.credit-purchase.manage", POOL_AUTHORITY, replenishAuthority);
    var requester = new MarketReplenishmentRequester(id -> {
      if (usersDown.get()) {
        throw new UsersUnavailableException();
      }
      return identity.get();
    }, memberships);
    return MockMvcBuilders.standaloneSetup(new MarketReplenishmentChannelController(authorization, requester, service))
        .setControllerAdvice(new MarketCreditChannelAdvice()).build();
  }

  private void denied(MockHttpServletRequestBuilder request, String code) throws Exception {
    mvc.perform(request).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(code));
  }

  private static void authenticate(String principal, String... authorities) {
    var granted = List.of(authorities).stream().map(SimpleGrantedAuthority::new).toList();
    SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal, null, granted));
  }

  private MockHttpServletRequestBuilder call(String body) {
    return callAs("service", body);
  }

  private MockHttpServletRequestBuilder callAs(String principalType, String body) {
    return post(ROUTE_BASE + pool + "/replenishments").contentType(MediaType.APPLICATION_JSON)
        .header("X-Principal-Type", principalType).header("X-Organization-Id", organization.toString())
        .header("X-Request-Id", "b8-replenish").header("traceparent", TRACE).content(body);
  }

  private String body(UUID tenant, String extra) {
    return "{\"organization_id\":\"" + tenant + "\",\"cohort_id\":\"" + cohort + "\",\"offer_id\":\"1234\","
        + "\"package_credits\":20000,\"additional_packages\":20,\"expected_version\":3,"
        + "\"replenishment_id\":\"" + replenishment + "\",\"requested_by\":\"" + teacher + "\"" + extra + "}";
  }

  private MarketChannelPort.PoolListing listing() {
    var amounts = new MarketCapacityPort.CapAmounts(new BigDecimal("4"), new BigDecimal("4"), BigDecimal.ZERO, BigDecimal.ZERO,
        new BigDecimal("2"));
    return new MarketChannelPort.PoolListing(new MarketCapacityPort.CapSnapshot(pool, "OPEN", 4, amounts), "1234", "DIRECT",
        20_000L);
  }
}
