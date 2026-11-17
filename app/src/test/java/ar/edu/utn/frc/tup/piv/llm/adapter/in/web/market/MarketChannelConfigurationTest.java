package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.market;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketCapacityPort.CapAmounts;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketChannelPort.OrderView;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketChannelPort.Position;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelCommands.PoolView;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketCreditChannelService;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayIdentityFilter;
import ar.edu.utn.frc.tup.piv.llm.configuration.IdentityHeaders;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** Candidate B8 configuration agreed for market-service: empty configuration
 * denies every route, and the purchase and pool scopes never authorize each
 * other's routes. */
class MarketChannelConfigurationTest {
  private static final String BASE = "/api/llm/internal/v1/credit-market";
  private static final String SERVICE = "market-service";
  private static final String PURCHASE = "llm.credit-purchase.manage";
  private static final String POOL = "llm.credit-pool.manage";
  private static final String TRACE = "00-11111111111111111111111111111111-1111111111111111-01";
  private static final String REQUEST_ID = "b8-request";
  private static final String OTHER_SERVICE = "other-service";
  private final UUID organization = UUID.randomUUID();
  private final UUID cohort = UUID.randomUUID();
  private final UUID student = UUID.randomUUID();
  private final UUID pool = UUID.randomUUID();
  private final UUID order = UUID.randomUUID();
  private MarketCreditChannelService service;

  @BeforeEach
  void setUp() {
    service = mock(MarketCreditChannelService.class);
    when(service.reserve(any(), any())).thenReturn(view("RESERVED", BigDecimal.ZERO));
    when(service.credit(any(), any())).thenReturn(view("DELIVERED", new BigDecimal("0.05")));
    when(service.cancel(any(), any())).thenReturn(view("CANCELLED", BigDecimal.ZERO));
    when(service.order(any(), any(), anyString())).thenReturn(view("RESERVED", BigDecimal.ZERO));
    when(service.link(any(), any())).thenReturn(poolView());
    when(service.pool(any(), any(), any())).thenReturn(poolView());
    when(service.close(any(), any(), any())).thenReturn(poolView());
  }

  @AfterEach
  void clear() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void approvedMarketServiceUsesEachScopeOnlyOnItsOwnRoutes() throws Exception {
    var mvc = mvc(new MarketChannelAuthorization(SERVICE, PURCHASE, POOL, ""));
    for (var route : routes()) {
      mvc.perform(service(route.request(), route.scope())).andExpect(status().isOk());
    }
  }

  @Test
  void purchaseAndPoolScopesNeverAuthorizeEachOther() throws Exception {
    var mvc = mvc(new MarketChannelAuthorization(SERVICE, PURCHASE, POOL, ""));
    for (var route : routes()) {
      denied(mvc, service(route.request(), other(route.scope())));
    }
    verifyNoInteractions(service);
  }

  @Test
  void emptyConfigurationDeniesEveryRouteEvenWithBothScopes() throws Exception {
    var mvc = mvc(new MarketChannelAuthorization("", "", "", ""));
    for (var route : routes()) {
      denied(mvc, service(route.request(), PURCHASE + "," + POOL));
    }
    verifyNoInteractions(service);
  }

  @Test
  void everyIdentityOtherThanTheConfiguredServiceIsDeniedOnEveryRoute() throws Exception {
    var mvc = mvc(new MarketChannelAuthorization(SERVICE, PURCHASE, POOL, ""));
    for (var route : routes()) {
      denied(mvc, user(route.request()));
      denied(mvc, serviceAs(OTHER_SERVICE, route.request(), PURCHASE + "," + POOL));
      denied(mvc, service(route.request(), PURCHASE + "," + POOL)
          .header(IdentityHeaders.DELEGATED_USER, UUID.randomUUID().toString()));
    }
    verifyNoInteractions(service);
  }

  @Test
  void bodyOrganizationMustMatchTheSignedOrganization() throws Exception {
    var mvc = mvc(new MarketChannelAuthorization(SERVICE, PURCHASE, POOL, ""));
    UUID foreign = UUID.randomUUID();
    List<MockHttpServletRequestBuilder> commands = List.of(
        post(BASE + "/pools/link").content(linkBody(foreign)),
        post(BASE + "/pools/" + pool + "/closure-requests").content(closeBody(foreign)),
        put(BASE + "/orders/" + order + "/reservation").content(reserveBody(foreign)),
        post(BASE + "/orders/" + order + "/delivery").content(settlementBody(foreign)),
        post(BASE + "/orders/" + order + "/cancellation").content(settlementBody(foreign)));
    for (var command : commands) {
      denied(mvc, service(command, PURCHASE + "," + POOL), "context_mismatch");
    }
    verifyNoInteractions(service);
  }

  @Test
  void missingSignedOrganizationIsDeniedWithoutReachingTheService() throws Exception {
    var mvc = mvc(new MarketChannelAuthorization(SERVICE, PURCHASE, POOL, ""));
    for (var route : routes()) {
      denied(mvc, base(route.request()).header(IdentityHeaders.PRINCIPAL_TYPE, "service")
          .header(IdentityHeaders.SERVICE_ID, SERVICE).header(IdentityHeaders.SERVICE_SCOPES, route.scope())
          .header(IdentityHeaders.REQUEST_ID, REQUEST_ID).header(IdentityHeaders.TRACEPARENT, TRACE));
    }
    verifyNoInteractions(service);
  }

  private MockMvc mvc(MarketChannelAuthorization authorization) {
    return MockMvcBuilders.standaloneSetup(new MarketCreditChannelController(authorization, service))
        .setControllerAdvice(new MarketCreditChannelAdvice())
        .addFilters(new GatewayIdentityFilter()).build();
  }

  private List<Route> routes() {
    String orders = BASE + "/orders/" + order;
    String pools = BASE + "/pools/" + pool;
    return List.of(
        new Route(post(BASE + "/pools/link").content(linkBody(organization)), POOL),
        new Route(get(pools).param("cohort_id", cohort.toString()), POOL),
        new Route(post(pools + "/closure-requests").content(closeBody(organization)), POOL),
        new Route(put(orders + "/reservation").content(reserveBody(organization)), PURCHASE),
        new Route(get(orders).param("cohort_id", cohort.toString()), PURCHASE),
        new Route(post(orders + "/delivery").content(settlementBody(organization)), PURCHASE),
        new Route(post(orders + "/cancellation").content(settlementBody(organization)), PURCHASE));
  }

  private void denied(MockMvc mvc, MockHttpServletRequestBuilder request) throws Exception {
    denied(mvc, request, "caller_not_authorized");
  }

  private void denied(MockMvc mvc, MockHttpServletRequestBuilder request, String code) throws Exception {
    mvc.perform(request).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value(code));
  }

  private MockHttpServletRequestBuilder service(MockHttpServletRequestBuilder request, String scopes) {
    return serviceAs(SERVICE, request, scopes);
  }

  private MockHttpServletRequestBuilder serviceAs(String serviceId, MockHttpServletRequestBuilder request,
      String scopes) {
    return base(request).header(IdentityHeaders.PRINCIPAL_TYPE, "service")
        .header(IdentityHeaders.SERVICE_ID, serviceId).header(IdentityHeaders.SERVICE_SCOPES, scopes)
        .header(IdentityHeaders.ORGANIZATION_ID, organization.toString())
        .header(IdentityHeaders.REQUEST_ID, REQUEST_ID).header(IdentityHeaders.TRACEPARENT, TRACE);
  }

  private MockHttpServletRequestBuilder user(MockHttpServletRequestBuilder request) {
    return base(request).header(IdentityHeaders.PRINCIPAL_TYPE, "user")
        .header(IdentityHeaders.USER_ID, UUID.randomUUID().toString())
        .header(IdentityHeaders.ORGANIZATION_ID, organization.toString())
        .header(IdentityHeaders.REQUEST_ID, REQUEST_ID).header(IdentityHeaders.TRACEPARENT, TRACE);
  }

  private static MockHttpServletRequestBuilder base(MockHttpServletRequestBuilder request) {
    return request.contentType(MediaType.APPLICATION_JSON);
  }

  private static String other(String scope) {
    return PURCHASE.equals(scope) ? POOL : PURCHASE;
  }

  private String linkBody(UUID tenant) {
    return "{\"organization_id\":\"" + tenant + "\",\"cohort_id\":\"" + cohort
        + "\",\"offer_id\":\"1234\",\"credits_quantity\":5000}";
  }

  private String closeBody(UUID tenant) {
    return "{\"organization_id\":\"" + tenant + "\",\"cohort_id\":\"" + cohort + "\"}";
  }

  private String reserveBody(UUID tenant) {
    return "{\"organization_id\":\"" + tenant + "\",\"cohort_id\":\"" + cohort + "\",\"offer_id\":\"1234\","
        + "\"capacity_pool_id\":\"" + pool + "\",\"student_id\":\"" + student + "\",\"credits_quantity\":5000}";
  }

  private String settlementBody(UUID tenant) {
    return "{\"organization_id\":\"" + tenant + "\",\"cohort_id\":\"" + cohort + "\",\"hold_id\":\"hold-1\"}";
  }

  private OrderView view(String state, BigDecimal delivered) {
    return new OrderView(UUID.randomUUID(), cohort, pool, student, new BigDecimal("0.05"), state, 1,
        new Position(delivered, BigDecimal.ZERO, BigDecimal.ZERO, delivered, false, BigDecimal.ZERO));
  }

  private PoolView poolView() {
    var amounts = new CapAmounts(new BigDecimal("0.10"), new BigDecimal("0.10"), BigDecimal.ZERO, BigDecimal.ZERO,
        BigDecimal.ZERO);
    return new PoolView(pool, "OPEN", 1, amounts, 5000, null);
  }

  private record Route(MockHttpServletRequestBuilder request, String scope) { }
}
