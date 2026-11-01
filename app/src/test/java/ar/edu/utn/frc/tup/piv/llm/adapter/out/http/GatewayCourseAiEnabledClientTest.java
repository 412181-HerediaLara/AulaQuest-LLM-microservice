package ar.edu.utn.frc.tup.piv.llm.adapter.out.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.p4.authz.ServiceTokenProvider;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.lang.reflect.Constructor;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

class GatewayCourseAiEnabledClientTest {

  private static final UUID COHORT = UUID.randomUUID();
  private static final Instant T0 = Instant.parse("2026-10-11T10:00:00Z");

  @AfterEach
  void clearMdc() {
    MDC.clear();
  }

  private static Object cohort(Boolean aiEnabled) throws Exception {
    return cohort(aiEnabled, null, null);
  }

  private static Object cohort(
      Boolean aiEnabled, String calibrationStatus, java.time.OffsetDateTime aiRequestedAt)
      throws Exception {
    Class<?> type =
        Class.forName(
            "ar.edu.utn.frc.tup.piv.llm.adapter.out.http.GatewayCourseAiEnabledClient$CohortResponse");
    Constructor<?> constructor =
        type.getDeclaredConstructor(Boolean.class, String.class, java.time.OffsetDateTime.class);
    constructor.setAccessible(true);
    return constructor.newInstance(aiEnabled, calibrationStatus, aiRequestedAt);
  }

  private static final class MutableClock extends Clock {
    private Instant now = T0;

    void advanceSeconds(long seconds) {
      now = now.plusSeconds(seconds);
    }

    @Override
    public ZoneOffset getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(java.time.ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return now;
    }
  }

  private record Chain(
      GatewayCourseAiEnabledClient client,
      MutableClock clock,
      RestClient.RequestHeadersSpec<?> headersSpec,
      RestClient.ResponseSpec responseSpec) { }

  private static final UUID ORG = UUID.fromString("a0000000-0000-4000-8000-000000000001");

  private static Chain chain() {
    return chain((audience, scopes, onBehalfOf, organizationId) -> "service-token");
  }

  private static Chain chain(ServiceTokenProvider provider) {
    return chain(provider, CourseCallOrganization.fixed(ORG));
  }

  private static Chain chain(ServiceTokenProvider provider, CourseCallOrganization organization) {
    RestClient client = mock(RestClient.class);
    RestClient.Builder builder = mock(RestClient.Builder.class);
    @SuppressWarnings("rawtypes")
    RestClient.RequestHeadersUriSpec uriSpec = mock(RestClient.RequestHeadersUriSpec.class);
    @SuppressWarnings("rawtypes")
    RestClient.RequestHeadersSpec headersSpec = mock(RestClient.RequestHeadersSpec.class);
    RestClient.ResponseSpec responseSpec = mock(RestClient.ResponseSpec.class);
    when(builder.baseUrl(anyString())).thenReturn(builder);
    when(builder.requestFactory(any(ClientHttpRequestFactory.class)))
        .thenReturn(builder);
    when(builder.build()).thenReturn(client);
    when(client.get()).thenReturn(uriSpec);
    when(uriSpec.uri(anyString(), any(Object[].class))).thenReturn(headersSpec);
    when(headersSpec.headers(any())).thenReturn(headersSpec);
    when(headersSpec.accept(any(MediaType.class))).thenReturn(headersSpec);
    when(headersSpec.retrieve()).thenReturn(responseSpec);
    MutableClock clock = new MutableClock();
    return new Chain(
        new GatewayCourseAiEnabledClient(
            builder,
            "http://gateway",
            new OrganizationServiceToken(provider),
            new GatewayCourseAiEnabledClient.CacheSettings(60, 1500, 3),
            clock,
            organization),
        clock,
        headersSpec,
        responseSpec);
  }

  private static RestClientResponseException http(HttpStatus status) {
    return new RestClientResponseException(
        "boom", status.value(), status.getReasonPhrase(), null, new byte[0], StandardCharsets.UTF_8);
  }

  @Test
  void missingOwnerIsNotCachedAndCanBeRegistered() throws Exception {
    java.util.concurrent.atomic.AtomicReference<Optional<UUID>> owner =
        new java.util.concurrent.atomic.AtomicReference<>(Optional.empty());
    Chain chain = chain((audience, scopes, behalf, org) -> "token",
        new CourseCallOrganization(id -> owner.get()));
    assertThat(chain.client().findAiEnabled(COHORT)).isEmpty();
    assertThat(chain.client().cachedCohorts()).isZero();
    verify(chain.responseSpec(), never()).body(any(Class.class));
    owner.set(Optional.of(ORG));
    when(chain.responseSpec().body(any(Class.class))).thenAnswer(inv -> cohort(true));
    assertThat(chain.client().findAiEnabled(COHORT)).contains(true);
    verify(chain.responseSpec()).body(any(Class.class));
  }

  @Test
  void registryFailureBacksOff() {
    Chain chain = chain((audience, scopes, behalf, org) -> "token",
        new CourseCallOrganization(id -> { throw new IllegalStateException(); }));
    assertThat(chain.client().findAiEnabled(COHORT)).isEmpty();
    assertThat(chain.client().cachedCohorts()).isEqualTo(1);
    assertThat(chain.client().findAiEnabled(COHORT)).isEmpty();
    verify(chain.responseSpec(), never()).body(any(Class.class));
  }

  @Test
  void returnsTrueAndFalseAsInformedByCourses() throws Exception {
    Chain chain = chain();
    when(chain.responseSpec().body(any(Class.class))).thenAnswer(inv -> cohort(true));
    assertThat(chain.client().findAiEnabled(COHORT)).contains(true);

    Chain other = chain();
    when(other.responseSpec().body(any(Class.class))).thenAnswer(inv -> cohort(false));
    assertThat(other.client().findAiEnabled(COHORT)).contains(false);
  }

  @Test
  void cachesTheValueUntilTheTtlExpires() throws Exception {
    Chain chain = chain();
    when(chain.responseSpec().body(any(Class.class))).thenAnswer(inv -> cohort(true));

    chain.client().findAiEnabled(COHORT);
    chain.clock().advanceSeconds(59);
    chain.client().findAiEnabled(COHORT);
    verify(chain.responseSpec(), times(1)).body(any(Class.class));

    chain.clock().advanceSeconds(2);
    chain.client().findAiEnabled(COHORT);
    verify(chain.responseSpec(), times(2)).body(any(Class.class));
  }

  @Test
  void reusesTheLastCachedValueWhenCoursesFailsAfterExpiry() throws Exception {
    Chain chain = chain();
    when(chain.responseSpec().body(any(Class.class)))
        .thenAnswer(inv -> cohort(false))
        .thenThrow(http(HttpStatus.SERVICE_UNAVAILABLE));

    chain.client().findAiEnabled(COHORT);
    chain.clock().advanceSeconds(120);

    assertThat(chain.client().findAiEnabled(COHORT)).contains(false);
  }

  @Test
  void neverAssumesAiWhenThereIsNoCachedValueAndCoursesFails() {
    Chain serverError = chain();
    when(serverError.responseSpec().body(any(Class.class))).thenThrow(http(HttpStatus.BAD_GATEWAY));
    assertThat(serverError.client().findAiEnabled(COHORT)).isEmpty();

    Chain forbidden = chain();
    when(forbidden.responseSpec().body(any(Class.class))).thenThrow(http(HttpStatus.FORBIDDEN));
    assertThat(forbidden.client().findAiEnabled(COHORT)).isEmpty();

    Chain timeout = chain();
    when(timeout.responseSpec().body(any(Class.class)))
        .thenThrow(new ResourceAccessException("timeout"));
    assertThat(timeout.client().findAiEnabled(COHORT)).isEmpty();
  }

  @Test
  void aMissingCohortIsNotAssumedWithAiAndDropsTheCachedValue() throws Exception {
    Chain chain = chain();
    when(chain.responseSpec().body(any(Class.class)))
        .thenAnswer(inv -> cohort(true))
        .thenThrow(http(HttpStatus.NOT_FOUND));

    assertThat(chain.client().findAiEnabled(COHORT)).contains(true);
    chain.clock().advanceSeconds(120);

    assertThat(chain.client().findAiEnabled(COHORT)).isEmpty();
  }

  @Test
  void anEmptyOrIncompleteBodyYieldsNoDataWithoutCache() throws Exception {
    Chain empty = chain();
    when(empty.responseSpec().body(any(Class.class))).thenReturn(null);
    assertThat(empty.client().findAiEnabled(COHORT)).isEmpty();

    Chain withoutFlag = chain();
    when(withoutFlag.responseSpec().body(any(Class.class))).thenAnswer(inv -> cohort(null));
    assertThat(withoutFlag.client().findAiEnabled(COHORT)).isEmpty();
  }

  @Test
  void doesNotRetryOnEveryCallWhileCoursesIsFailing() {
    Chain chain = chain();
    when(chain.responseSpec().body(any(Class.class)))
        .thenThrow(new ResourceAccessException("timeout"));

    assertThat(chain.client().findAiEnabled(COHORT)).isEmpty();
    chain.clock().advanceSeconds(5);
    assertThat(chain.client().findAiEnabled(COHORT)).isEmpty();
    verify(chain.responseSpec(), times(1)).body(any(Class.class));

    chain.clock().advanceSeconds(6);
    assertThat(chain.client().findAiEnabled(COHORT)).isEmpty();
    verify(chain.responseSpec(), times(2)).body(any(Class.class));
  }

  @Test
  void recoversAsSoonAsTheBackoffEndsAndCoursesAnswers() throws Exception {
    Chain chain = chain();
    when(chain.responseSpec().body(any(Class.class)))
        .thenThrow(http(HttpStatus.BAD_GATEWAY))
        .thenAnswer(inv -> cohort(false));

    assertThat(chain.client().findAiEnabled(COHORT)).isEmpty();
    chain.clock().advanceSeconds(11);

    assertThat(chain.client().findAiEnabled(COHORT)).contains(false);
  }

  @Test
  void usesABoundedRequestFactoryThatDoesNotFollowRedirects() {
    RestClient.Builder builder = mock(RestClient.Builder.class);
    when(builder.baseUrl(anyString())).thenReturn(builder);
    when(builder.requestFactory(any(ClientHttpRequestFactory.class)))
        .thenReturn(builder);
    when(builder.build()).thenReturn(mock(RestClient.class));

    new GatewayCourseAiEnabledClient(
        builder,
        "http://gateway",
        new OrganizationServiceToken((audience, scopes, onBehalfOf, organizationId) -> "service-token"),
        60,
        1500,
        new MutableClock());

    ArgumentCaptor<ClientHttpRequestFactory> factory =
        ArgumentCaptor.forClass(ClientHttpRequestFactory.class);
    verify(builder).requestFactory(factory.capture());
    assertThat(factory.getValue()).isInstanceOf(JdkClientHttpRequestFactory.class);
  }

  @Test
  void concurrentLookupsOfTheSameCohortShareASingleQuery() throws Exception {
    Chain chain = chain();
    AtomicInteger queries = new AtomicInteger();
    when(chain.responseSpec().body(any(Class.class)))
        .thenAnswer(
            inv -> {
              queries.incrementAndGet();
              Thread.sleep(150);
              return cohort(true);
            });
    int callers = 8;
    ExecutorService pool = Executors.newFixedThreadPool(callers);
    CountDownLatch start = new CountDownLatch(1);
    List<Future<Optional<Boolean>>> results = new ArrayList<>();
    for (int i = 0; i < callers; i++) {
      results.add(
          pool.submit(
              () -> {
                start.await();
                return chain.client().findAiEnabled(COHORT);
              }));
    }
    start.countDown();

    for (Future<Optional<Boolean>> result : results) {
      assertThat(result.get(10, TimeUnit.SECONDS)).contains(true);
    }
    pool.shutdown();
    assertThat(queries.get()).isEqualTo(1);
  }

  @Test
  void logsTheFirstFailureAsWarnAndRepeatedFailuresAsDebug() throws Exception {
    ch.qos.logback.classic.Logger logger =
        (ch.qos.logback.classic.Logger)
            LoggerFactory.getLogger(GatewayCourseAiEnabledClient.class);
    Level previous = logger.getLevel();
    logger.setLevel(Level.DEBUG);
    ListAppender<ILoggingEvent> appender = new ListAppender<>();
    appender.start();
    logger.addAppender(appender);
    try {
      Chain chain = chain();
      when(chain.responseSpec().body(any(Class.class)))
          .thenThrow(new ResourceAccessException("timeout"))
          .thenThrow(new ResourceAccessException("timeout"))
          .thenAnswer(inv -> cohort(true))
          .thenThrow(new ResourceAccessException("timeout"));

      chain.client().findAiEnabled(COHORT);
      chain.clock().advanceSeconds(11);
      chain.client().findAiEnabled(COHORT);
      chain.clock().advanceSeconds(11);
      chain.client().findAiEnabled(COHORT);
      chain.clock().advanceSeconds(61);
      chain.client().findAiEnabled(COHORT);

      assertThat(appender.list)
          .extracting(ILoggingEvent::getLevel)
          .containsExactly(Level.WARN, Level.DEBUG, Level.WARN);
    } finally {
      logger.detachAppender(appender);
      logger.setLevel(previous);
    }
  }

  @Test
  void theCacheNeverGrowsPastItsLimit() throws Exception {
    Chain chain = chain();
    when(chain.responseSpec().body(any(Class.class))).thenAnswer(inv -> cohort(true));

    for (int i = 0; i < 1100; i++) {
      assertThat(chain.client().findAiEnabled(UUID.randomUUID())).contains(true);
    }

    assertThat(chain.client().cachedCohorts()).isLessThanOrEqualTo(1000);
  }

  @Test
  void aNullCohortIsNotQueried() {
    Chain chain = chain();

    assertThat(chain.client().findAiEnabled(null)).isEqualTo(Optional.empty());
    verify(chain.responseSpec(), times(0)).body(any(Class.class));
  }

  @Test
  @SuppressWarnings("unchecked")
  void propagatesTheServiceTokenAndTheCorrelationFromTheMdc() throws Exception {
    MDC.put("requestId", "req-9");
    MDC.put("traceparent", "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01");
    Chain chain = chain();
    when(chain.responseSpec().body(any(Class.class))).thenAnswer(inv -> cohort(true));

    chain.client().findAiEnabled(COHORT);

    ArgumentCaptor<Consumer<HttpHeaders>> captor = ArgumentCaptor.forClass(Consumer.class);
    verify(chain.headersSpec()).headers(captor.capture());
    HttpHeaders sent = new HttpHeaders();
    captor.getValue().accept(sent);
    assertThat(sent.getFirst(HttpHeaders.AUTHORIZATION)).isEqualTo("Bearer service-token");
    assertThat(sent.getFirst("X-Request-Id")).isEqualTo("req-9");
    assertThat(sent.getFirst("traceparent"))
        .isEqualTo("00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01");
  }

  @SuppressWarnings("unchecked")
  private static String sentAuthorization(Chain chain) {
    ArgumentCaptor<Consumer<HttpHeaders>> captor = ArgumentCaptor.forClass(Consumer.class);
    verify(chain.headersSpec()).headers(captor.capture());
    HttpHeaders sent = new HttpHeaders();
    captor.getValue().accept(sent);
    return sent.getFirst(HttpHeaders.AUTHORIZATION);
  }

  @Test
  @SuppressWarnings("unchecked")
  void theTokenIsRequestedForTheCourseAudienceAndTheCohortOrganization() throws Exception {
    java.util.List<String> requested = new java.util.ArrayList<>();
    Chain chain = chain((audience, scopes, onBehalfOf, organizationId) -> {
      requested.add(audience + "|" + scopes + "|" + onBehalfOf + "|" + organizationId);
      return "org-token";
    });
    when(chain.responseSpec().body(any(Class.class))).thenAnswer(inv -> cohort(true));

    assertThat(chain.client().findAiEnabled(COHORT)).contains(true);

    assertThat(sentAuthorization(chain)).isEqualTo("Bearer org-token");
    assertThat(requested).containsExactly("course-service|[course.enrollment.read]|null|" + ORG);
  }

  @Test
  void aFailingTokenIssuerYieldsNoDataAndBacksOff() {
    java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
    Chain chain = chain((audience, scopes, onBehalfOf, organizationId) -> {
      calls.incrementAndGet();
      throw new IllegalStateException("Users no emitió el token");
    });
    when(chain.headersSpec().headers(any()))
        .thenAnswer(
            inv -> {
              Consumer<HttpHeaders> consumer = inv.getArgument(0);
              consumer.accept(new HttpHeaders());
              return chain.headersSpec();
            });

    assertThat(chain.client().findAiEnabled(COHORT)).isEmpty();
    assertThat(chain.client().findAiEnabled(COHORT)).isEmpty();
    assertThat(calls).hasValue(1);
  }

  @Test
  @SuppressWarnings("unchecked")
  void generatesARequestIdWhenThereIsNoCorrelation() throws Exception {
    Chain chain = chain();
    when(chain.responseSpec().body(any(Class.class))).thenAnswer(inv -> cohort(true));

    chain.client().findAiEnabled(COHORT);

    ArgumentCaptor<Consumer<HttpHeaders>> captor = ArgumentCaptor.forClass(Consumer.class);
    verify(chain.headersSpec()).headers(captor.capture());
    HttpHeaders sent = new HttpHeaders();
    captor.getValue().accept(sent);
    assertThat(sent.getFirst("X-Request-Id")).isNotBlank();
    assertThat(sent.getFirst("traceparent")).isNull();
  }

  @Test
  @SuppressWarnings({"unchecked", "rawtypes"})
  void statesTheOrganizationBecauseCoursesCannotTellItFromAServiceToken() throws Exception {
    UUID organization = UUID.fromString("a0000000-0000-4000-8000-000000000001");
    RestClient client = mock(RestClient.class);
    RestClient.Builder builder = mock(RestClient.Builder.class);
    RestClient.RequestHeadersUriSpec uriSpec = mock(RestClient.RequestHeadersUriSpec.class);
    RestClient.RequestHeadersSpec headersSpec = mock(RestClient.RequestHeadersSpec.class);
    RestClient.ResponseSpec responseSpec = mock(RestClient.ResponseSpec.class);
    when(builder.baseUrl(anyString())).thenReturn(builder);
    when(builder.requestFactory(any(ClientHttpRequestFactory.class))).thenReturn(builder);
    when(builder.build()).thenReturn(client);
    when(client.get()).thenReturn(uriSpec);
    when(uriSpec.uri(anyString(), any(Object[].class))).thenReturn(headersSpec);
    when(headersSpec.headers(any())).thenReturn(headersSpec);
    when(headersSpec.accept(any(MediaType.class))).thenReturn(headersSpec);
    when(headersSpec.retrieve()).thenReturn(responseSpec);
    when(responseSpec.body(any(Class.class))).thenAnswer(inv -> cohort(true));
    GatewayCourseAiEnabledClient scoped =
        new GatewayCourseAiEnabledClient(
            builder,
            "http://gateway",
            new OrganizationServiceToken((audience, scopes, onBehalfOf, organizationId) -> "service-token"),
            new GatewayCourseAiEnabledClient.CacheSettings(60, 1500, 3),
            new MutableClock(),
            CourseCallOrganization.fixed(organization));

    assertThat(scoped.findAiEnabled(COHORT)).contains(true);

    verify(uriSpec)
        .uri(
            "/api/course/course-cohorts/{courseCohortId}?organization_id={organizationId}",
            COHORT,
            organization);
  }

  @Test
  void findStatusReturnsAiEnabledAndCalibrationStatus() throws Exception {
    Chain chain = chain();
    when(chain.responseSpec().body(any(Class.class)))
        .thenAnswer(inv -> cohort(true, "APPROVED", null));

    var status = chain.client().findStatus(COHORT);
    assertThat(status).isPresent();
    assertThat(status.get().aiEnabled()).isTrue();
    assertThat(status.get().calibrationStatus()).isEqualTo("APPROVED");
    assertThat(status.get().isEffective()).isTrue();
  }

  @Test
  void findStatusReturnsEmptyForNullOrNotFound() {
    Chain chain = chain();
    assertThat(chain.client().findStatus(null)).isEmpty();

    when(chain.responseSpec().body(any(Class.class)))
        .thenThrow(http(HttpStatus.NOT_FOUND));
    assertThat(chain.client().findStatus(COHORT)).isEmpty();
  }

  @Test
  void findStatusPreservesCachedValueWhenCoursesTimesOutAfterApproved() throws Exception {
    Chain chain = chain();
    when(chain.responseSpec().body(any(Class.class)))
        .thenAnswer(inv -> cohort(true, "APPROVED", null))
        .thenThrow(new ResourceAccessException("timeout"));

    var status = chain.client().findStatus(COHORT);
    assertThat(status).isPresent();
    assertThat(status.get().aiEnabled()).isTrue();
    assertThat(status.get().calibrationStatus()).isEqualTo("APPROVED");
    assertThat(status.get().isEffective()).isTrue();

    // Vence el TTL normal (60 s configurados en el test)
    chain.clock().advanceSeconds(61);

    // Ante timeout de Courses, se activa el backoff pero se preserva el último valor conocido
    var statusAfterTimeout = chain.client().findStatus(COHORT);
    assertThat(statusAfterTimeout).isPresent();
    assertThat(statusAfterTimeout.get().aiEnabled()).isTrue();
    assertThat(statusAfterTimeout.get().calibrationStatus()).isEqualTo("APPROVED");
    assertThat(statusAfterTimeout.get().isEffective()).isTrue();

    // Dentro de la ventana de backoff de falla no reintenta ni descarta el valor cacheado
    chain.clock().advanceSeconds(5);
    var statusInBackoff = chain.client().findStatus(COHORT);
    assertThat(statusInBackoff).isPresent();
    assertThat(statusInBackoff.get().aiEnabled()).isTrue();
    assertThat(statusInBackoff.get().calibrationStatus()).isEqualTo("APPROVED");
    verify(chain.responseSpec(), times(2)).body(any(Class.class));
  }

  @Test
  void evictionForcesRefreshAndFailureDoesNotReuseTheOldValue() throws Exception {
    Chain chain = chain();
    when(chain.responseSpec().body(any(Class.class)))
        .thenAnswer(inv -> cohort(true))
        .thenAnswer(inv -> cohort(false))
        .thenThrow(http(HttpStatus.SERVICE_UNAVAILABLE));
    assertThat(chain.client().findAiEnabled(COHORT)).contains(true);
    chain.client().evict(null);
    chain.client().evict(UUID.randomUUID());
    assertThat(chain.client().findAiEnabled(COHORT)).contains(true);
    chain.client().evict(COHORT);
    assertThat(chain.client().findAiEnabled(COHORT)).contains(false);
    chain.client().evict(COHORT);
    assertThat(chain.client().findAiEnabled(COHORT)).isEmpty();
    verify(chain.responseSpec(), times(3)).body(any(Class.class));
  }

  @Test
  void evictionWaitsForInflightRefreshAndRemovesItsResult() throws Exception {
    Chain chain = chain();
    CountDownLatch entered = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    CountDownLatch evictionStarted = new CountDownLatch(1);
    when(chain.responseSpec().body(any(Class.class)))
        .thenAnswer(inv -> {
          entered.countDown();
          assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
          return cohort(true);
        }).thenAnswer(inv -> cohort(false));
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      Future<Optional<Boolean>> refresh = pool.submit(() -> chain.client().findAiEnabled(COHORT));
      assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
      Future<?> eviction = pool.submit(() -> {
        evictionStarted.countDown();
        chain.client().evict(COHORT);
      });
      assertThat(evictionStarted.await(10, TimeUnit.SECONDS)).isTrue();
      assertThat(eviction.isDone()).isFalse();
      release.countDown();
      assertThat(refresh.get(10, TimeUnit.SECONDS)).contains(true);
      eviction.get(10, TimeUnit.SECONDS);
      assertThat(chain.client().findAiEnabled(COHORT)).contains(false);
      verify(chain.responseSpec(), times(2)).body(any(Class.class));
    } finally {
      release.countDown();
      pool.shutdownNow();
    }
  }
}
