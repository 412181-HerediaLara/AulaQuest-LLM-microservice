package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.market;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketCapacityPort.CapAmounts;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketCapacityPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketCapacityPort.CapSnapshot;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketChannelPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketChannelPort.Closure;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketChannelPort.OrderView;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketChannelPort.Position;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelCommands.PoolView;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelException;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelException.Code;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketCreditChannelService;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.IdempotencyConflictException;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class MarketCreditChannelControllerTest {
  private static final String BASE = "/api/llm/internal/v1/credit-market";
  private static final String TRACE = "00-11111111111111111111111111111111-1111111111111111-01";
  private static final String PURCHASE = "test.agreed.purchase";
  private static final String POOL = "test.agreed.pool";
  private final UUID organization = UUID.randomUUID();
  private final UUID cohort = UUID.randomUUID();
  private final UUID student = UUID.randomUUID();
  private final UUID pool = UUID.randomUUID();
  private final UUID order = UUID.randomUUID();
  private MarketCreditChannelService service;
  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    service = mock(MarketCreditChannelService.class);
    mvc = mvc(new MarketChannelAuthorization("tpi-market, other", PURCHASE, POOL, ""));
    authenticate("tpi-market", PURCHASE, POOL);
  }

  @AfterEach
  void clear() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void reservationAnswersTheCandidateSnakeCaseContract() throws Exception {
    when(service.reserve(any(), any())).thenReturn(view("RESERVED", BigDecimal.ZERO));
    mvc.perform(service(put(BASE + "/orders/" + order + "/reservation")).content(reserveBody(organization)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.contract_version").value("b8-candidate-2"))
        .andExpect(jsonPath("$.order_id").value(order.toString()))
        .andExpect(jsonPath("$.organization_id").value(organization.toString()))
        .andExpect(jsonPath("$.cohort_id").value(cohort.toString()))
        .andExpect(jsonPath("$.credits_quantity").value(5000))
        .andExpect(jsonPath("$.reservation_status").value("RESERVED"))
        .andExpect(jsonPath("$.delivery_status").value("NOT_DELIVERED"))
        .andExpect(jsonPath("$.delivery").doesNotExist())
        .andExpect(jsonPath("$.rejection_code").doesNotExist());
  }

  @Test
  void closureSupportsTheDeployedRequestShapeAndRequiresExplicitRollout() throws Exception {
    UUID hold = UUID.randomUUID();
    UUID proof = UUID.randomUUID();
    var body = "{\"contract_version\":\"b8-candidate-1\",\"hold_id\":\"" + hold + "\",\"reason\":\"blocked\"}";
    String route = BASE + "/orders/" + order + "/closure";
    mvc.perform(service(post(route)).content(body)).andExpect(status().isNotFound());
    verifyNoInteractions(service);
    var enabled = MockMvcBuilders.standaloneSetup(new MarketCreditChannelController(
        new MarketChannelAuthorization("tpi-market", PURCHASE, POOL, ""), service, true))
        .setControllerAdvice(new MarketCreditChannelAdvice()).build();
    when(service.closeUndelivered(any(), eq(null), eq(order.toString()), eq(hold.toString()), eq("blocked")))
        .thenReturn(new MarketCapacityPort.Disposition(proof, UUID.randomUUID(), "CLOSED_UNDELIVERED",
            java.time.Instant.EPOCH, hold.toString()));
    enabled.perform(service(post(route)).content(body)).andExpect(status().isOk())
        .andExpect(jsonPath("$.state").value("CLOSED_UNDELIVERED"))
        .andExpect(jsonPath("$.proof_id").value(proof.toString()));
    enabled.perform(service(post(route)).content(body.replace("b8-candidate-1", "unknown")))
        .andExpect(status().isBadRequest());
    when(service.closeUndelivered(any(), eq(null), eq(order.toString()), eq(hold.toString()), eq("blocked")))
        .thenThrow(new MarketChannelException(Code.PAYMENT_UNVERIFIABLE));
    enabled.perform(service(post(route)).content(body)).andExpect(status().isServiceUnavailable());
  }

  @Test
  void candidateOneLinkPayloadNeedsNoPackageCreditsFieldAndKeepsExplicitRejections() throws Exception {
    var channel = mock(MarketChannelPort.class);
    var capacity = mock(MarketCapacityPort.class);
    service = new MarketCreditChannelService(capacity, channel);
    mvc = mvc(new MarketChannelAuthorization("tpi-market", PURCHASE, POOL, ""));
    when(channel.managed(any())).thenReturn(true);
    when(channel.directPool(any(), eq("1234"))).thenReturn(Optional.of(pool));
    when(channel.packageCredits(any(), eq(pool))).thenReturn(Optional.of(5000L));
    var amounts = new CapAmounts(new BigDecimal("0.10"), new BigDecimal("0.10"),
        BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
    when(capacity.inspect(any(), eq(pool))).thenReturn(new CapSnapshot(pool, "OPEN", 1, amounts));
    String legacy = "{\"organization_id\":\"" + organization + "\",\"cohort_id\":\"" + cohort
        + "\",\"offer_id\":\"1234\",\"credits_quantity\":5000}";
    mvc.perform(service(post(BASE + "/pools/link")).content(legacy)).andExpect(status().isOk())
        .andExpect(jsonPath("$.contract_version").value("b8-candidate-2"))
        .andExpect(jsonPath("$.package_credits").value(5000))
        .andExpect(jsonPath("$.packages_available").value(2));
    mvc.perform(service(post(BASE + "/pools/link")).content(legacy.replace(",\"credits_quantity\":5000", "")))
        .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("invalid_request"));
    mvc.perform(service(post(BASE + "/pools/link")).content(legacy.replace("5000", "10000")))
        .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("package_mismatch"));
    when(channel.packageCredits(any(), eq(pool))).thenReturn(Optional.empty());
    mvc.perform(service(post(BASE + "/pools/link")).content(legacy))
        .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("package_not_configured"));
    verify(capacity).inspect(any(), eq(pool));
    verifyNoMoreInteractions(capacity);
  }

  @Test
  void deliveredAndRejectedOrdersExposeTheirOwnFields() throws Exception {
    when(service.credit(any(), any())).thenReturn(view("DELIVERED", new BigDecimal("0.05")));
    mvc.perform(service(post(BASE + "/orders/" + order + "/delivery")).content(settlementBody("hold-1")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.delivery_status").value("DELIVERED"))
        .andExpect(jsonPath("$.delivery.credits_delivered").value(5000))
        .andExpect(jsonPath("$.delivery.credits_applied").value(2000))
        .andExpect(jsonPath("$.delivery.credits_in_use").value(0))
        .andExpect(jsonPath("$.delivery.credits_remaining").value(3000))
        .andExpect(jsonPath("$.delivery.backing_restricted").value(false));
    when(service.order(any(), eq(cohort), eq(order.toString()))).thenReturn(view("REJECTED", BigDecimal.ZERO));
    mvc.perform(service(get(BASE + "/orders/" + order).param("cohort_id", cohort.toString())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.reservation_status").value("REJECTED"))
        .andExpect(jsonPath("$.rejection_code").value("INSUFFICIENT_CAPACITY"));
    when(service.cancel(any(), any())).thenReturn(view("CANCELLED", BigDecimal.ZERO));
    mvc.perform(service(post(BASE + "/orders/" + order + "/cancellation")).content(settlementBody(null)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.reservation_status").value("CANCELLED"));
  }

  @Test
  void poolOperationsAnswerCapacityLinkAndClosureFields() throws Exception {
    var amounts = new CapAmounts(new BigDecimal("0.10"), new BigDecimal("0.05"), new BigDecimal("0.05"),
        BigDecimal.ZERO, BigDecimal.ZERO);
    when(service.link(any(), any())).thenReturn(new PoolView(pool, "OPEN", 1, amounts, 5000, null));
    mvc.perform(service(post(BASE + "/pools/link")).content("{\"organization_id\":\"" + organization
        + "\",\"cohort_id\":\"" + cohort + "\",\"offer_id\":\"offer\",\"credits_quantity\":5000}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.capacity_pool_id").value(pool.toString()))
        .andExpect(jsonPath("$.credits_policy").value("CREDITS_V1"))
        .andExpect(jsonPath("$.allocated_credits").value(10000))
        .andExpect(jsonPath("$.available_credits").value(5000))
        .andExpect(jsonPath("$.package_credits").value(5000))
        .andExpect(jsonPath("$.packages_available").value(1))
        .andExpect(jsonPath("$.released_credits").doesNotExist());
    when(service.pool(any(), eq(cohort), eq(pool))).thenReturn(new PoolView(pool, "OPEN", 1, amounts, 0, null));
    mvc.perform(service(get(BASE + "/pools/" + pool).param("cohort_id", cohort.toString())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.package_credits").doesNotExist());
    when(service.close(any(), eq(cohort), eq(pool)))
        .thenReturn(new PoolView(pool, "CLOSING", 2, amounts, 0, new Closure(new BigDecimal("0.05"), true)));
    mvc.perform(service(post(BASE + "/pools/" + pool + "/closure-requests"))
        .content("{\"organization_id\":\"" + organization + "\",\"cohort_id\":\"" + cohort + "\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.state").value("CLOSING"))
        .andExpect(jsonPath("$.released_credits").value(5000))
        .andExpect(jsonPath("$.commitments_pending").value(true));
  }

  @Test
  void everyIncompleteOrUnapprovedTechnicalIdentityIsDeniedWithoutReachingTheService() throws Exception {
    String body = reserveBody(organization);
    String url = BASE + "/orders/" + order + "/reservation";
    SecurityContextHolder.clearContext();
    denied(service(put(url)).content(body), "caller_not_authorized");
    authenticate("tpi-market", PURCHASE);
    denied(base(put(url)).content(body).header("X-Principal-Type", "user").header("X-Organization-Id", organization.toString())
        .header("X-Request-Id", "r").header("traceparent", TRACE), "caller_not_authorized");
    denied(service(put(url)).content(body).header("X-Delegated-User", UUID.randomUUID().toString()), "caller_not_authorized");
    denied(base(put(url)).content(body).header("X-Principal-Type", "service").header("X-Request-Id", "r")
        .header("traceparent", TRACE), "caller_not_authorized");
    authenticate("unknown-service", PURCHASE);
    denied(service(put(url)).content(body), "caller_not_authorized");
    authenticate("tpi-market", POOL);
    denied(service(put(url)).content(body), "caller_not_authorized");
    authenticate("tpi-market", PURCHASE);
    denied(service(put(url)).content(reserveBody(UUID.randomUUID())), "context_mismatch");
    mvc.perform(service(put(url)).content(body.replace("\"organization_id\":\"" + organization + "\",", "")))
        .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("invalid_request"));
    SecurityContextHolder.clearContext();
    denied(service(put(url)).content(body.replace("\"organization_id\":\"" + organization + "\",", "")),
        "caller_not_authorized");
    authenticate("tpi-market", PURCHASE);
    mvc.perform(base(put(url)).content(body).header("X-Principal-Type", "service")
        .header("X-Organization-Id", organization.toString()).header("X-Request-Id", "r"))
        .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("invalid_request"));
    var unconfigured = mvc(new MarketChannelAuthorization("", "", "", ""));
    unconfigured.perform(service(put(url)).content(body)).andExpect(status().isForbidden());
    verifyNoInteractions(service);
  }

  @Test
  void fractionalTextualAndOverflowCreditsAreRejectedBeforeTheApplication() throws Exception {
    for (String quantity : new String[]{"5000.5", "5000.0", "5e3", "\"5000\"", "9223372036854775808"}) {
      String body = reserveBody(organization).replace("5000", quantity);
      mvc.perform(service(put(BASE + "/orders/" + order + "/reservation")).content(body))
          .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("invalid_request"));
      String link = "{\"organization_id\":\"" + organization + "\",\"cohort_id\":\"" + cohort
          + "\",\"offer_id\":\"1234\",\"credits_quantity\":" + quantity + "}";
      mvc.perform(service(post(BASE + "/pools/link")).content(link))
          .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("invalid_request"));
    }
    verifyNoInteractions(service);
  }

  @Test
  void typedRejectionsMapToStableStatusesAndRetryHints() throws Exception {
    for (Code code : Code.values()) {
      org.mockito.Mockito.doThrow(new MarketChannelException(code)).when(service).order(any(), any(), anyString());
      mvc.perform(service(get(BASE + "/orders/" + order).param("cohort_id", cohort.toString())))
          .andExpect(status().is(MarketCreditChannelAdvice.status(code).value()))
          .andExpect(jsonPath("$.code").value(code.name().toLowerCase(java.util.Locale.ROOT)))
          .andExpect(jsonPath("$.retryable").value(code.retryable()));
    }
    assertThat(MarketCreditChannelAdvice.status(Code.PAYMENT_UNVERIFIABLE)).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
    assertThat(MarketCreditChannelAdvice.status(Code.PAYMENT_HELD)).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    assertThat(MarketCreditChannelAdvice.status(Code.DELIVERY_BLOCKED)).isEqualTo(HttpStatus.CONFLICT);
    assertThat(MarketCreditChannelAdvice.status(Code.ORDER_NOT_FOUND)).isEqualTo(HttpStatus.NOT_FOUND);
  }

  @Test
  void transportAndUnexpectedFailuresAreUnknownOutcomesWithoutInternalDetails() throws Exception {
    String url = BASE + "/orders/" + order + "/delivery";
    when(service.credit(any(), any())).thenThrow(new IdempotencyConflictException("secret-terms", null));
    mvc.perform(service(post(url)).content(settlementBody("h"))).andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("idempotency_conflict"));
    org.mockito.Mockito.reset(service);
    when(service.credit(any(), any())).thenThrow(new QueryTimeoutException("secret-sql"));
    mvc.perform(service(post(url)).content(settlementBody("h"))).andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.retryable").value(true));
    org.mockito.Mockito.reset(service);
    when(service.credit(any(), any())).thenThrow(new IllegalStateException("secret-state"));
    var body = mvc.perform(service(post(url)).content(settlementBody("h"))).andExpect(status().isInternalServerError())
        .andReturn().getResponse().getContentAsString();
    assertThat(body).doesNotContain("secret");
    mvc.perform(service(post(BASE + "/orders/not-a-uuid/delivery")).content(settlementBody("h")))
        .andExpect(status().isBadRequest());
    mvc.perform(service(post(url)).content("{not json")).andExpect(status().isBadRequest());
    mvc.perform(service(get(BASE + "/orders/" + order))).andExpect(status().isBadRequest());
    org.mockito.Mockito.reset(service);
    when(service.credit(any(), any())).thenThrow(new IllegalArgumentException("secret-invariant"));
    var invariant = mvc.perform(service(post(url)).content(settlementBody("h"))).andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.code").value("credit_market_internal_error")).andReturn().getResponse().getContentAsString();
    assertThat(invariant).doesNotContain("secret");
  }

  // Why PersonRoutePermissionsTest lists this controller as SERVICE_ONLY:
  // no route carries @RequirePermission because no person may reach any.
  @Test
  void everyRouteRejectsPeopleAndDelegatedUsersBeforeTheService() throws Exception {
    authenticate("tpi-market", PURCHASE, POOL);
    String orders = BASE + "/orders/" + order;
    String pools = BASE + "/pools/" + pool;
    List<MockHttpServletRequestBuilder> routes = List.of(
        post(BASE + "/pools/link").content("{\"organization_id\":\"" + organization + "\"}"),
        get(pools).param("cohort_id", cohort.toString()),
        post(pools + "/closure-requests").content("{\"organization_id\":\"" + organization + "\"}"),
        put(orders + "/reservation").content(reserveBody(organization)),
        get(orders).param("cohort_id", cohort.toString()),
        post(orders + "/delivery").content(settlementBody("h")),
        post(orders + "/cancellation").content(settlementBody("h")));
    for (var route : routes) {
      denied(base(route).header("X-Principal-Type", "user").header("X-Organization-Id", organization.toString())
          .header("X-Request-Id", "r").header("traceparent", TRACE), "caller_not_authorized");
    }
    for (var route : List.of(put(orders + "/reservation").content(reserveBody(organization)),
        post(orders + "/delivery").content(settlementBody("h")), get(orders).param("cohort_id", cohort.toString()))) {
      denied(service(route).header("X-Delegated-User", UUID.randomUUID().toString()), "caller_not_authorized");
    }
    verifyNoInteractions(service);
  }

  private MockMvc mvc(MarketChannelAuthorization authorization) {
    return MockMvcBuilders.standaloneSetup(new MarketCreditChannelController(authorization, service))
        .setControllerAdvice(new MarketCreditChannelAdvice()).build();
  }

  private void denied(MockHttpServletRequestBuilder request, String code) throws Exception {
    mvc.perform(request).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(code));
  }

  private static void authenticate(String principal, String... authorities) {
    var granted = List.of(authorities).stream().map(SimpleGrantedAuthority::new).toList();
    SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal, null, granted));
  }

  private MockHttpServletRequestBuilder service(MockHttpServletRequestBuilder request) {
    return base(request).header("X-Principal-Type", "service").header("X-Organization-Id", organization.toString())
        .header("X-Request-Id", "b8-request").header("traceparent", TRACE);
  }

  private static MockHttpServletRequestBuilder base(MockHttpServletRequestBuilder request) {
    return request.contentType(MediaType.APPLICATION_JSON);
  }

  private String reserveBody(UUID tenant) {
    return "{\"organization_id\":\"" + tenant + "\",\"cohort_id\":\"" + cohort + "\",\"offer_id\":\"offer\","
        + "\"capacity_pool_id\":\"" + pool + "\",\"student_id\":\"" + student + "\",\"credits_quantity\":5000}";
  }

  private String settlementBody(String hold) {
    return "{\"organization_id\":\"" + organization + "\",\"cohort_id\":\"" + cohort + "\""
        + (hold == null ? "" : ",\"hold_id\":\"" + hold + "\"") + "}";
  }

  private OrderView view(String state, BigDecimal delivered) {
    var position = delivered.signum() == 0
        ? new Position(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, false, BigDecimal.ZERO)
        : new Position(delivered, new BigDecimal("0.02"), BigDecimal.ZERO, new BigDecimal("0.03"), false, BigDecimal.ZERO);
    return new OrderView(UUID.randomUUID(), cohort, pool, student, new BigDecimal("0.05"), state, 1, position);
  }
}
