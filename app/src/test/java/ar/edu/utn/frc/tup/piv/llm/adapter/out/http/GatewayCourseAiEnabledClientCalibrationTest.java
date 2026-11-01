package ar.edu.utn.frc.tup.piv.llm.adapter.out.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import java.lang.reflect.Constructor;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/** Permiso de calibración a partir de ai_enabled, calibration_status y ai_requested_at. */
class GatewayCourseAiEnabledClientCalibrationTest {

  private static final UUID COHORT = UUID.randomUUID();
  private static final Instant T0 = Instant.parse("2026-10-21T10:00:00Z");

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
      RestClient.ResponseSpec responseSpec) { }

  private static Chain chain() {
    RestClient client = mock(RestClient.class);
    RestClient.Builder builder = mock(RestClient.Builder.class);
    @SuppressWarnings("rawtypes")
    RestClient.RequestHeadersUriSpec uriSpec = mock(RestClient.RequestHeadersUriSpec.class);
    @SuppressWarnings("rawtypes")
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
    MutableClock clock = new MutableClock();
    GatewayCourseAiEnabledClient instance =
        new GatewayCourseAiEnabledClient(
            builder,
            "http://gateway",
            new OrganizationServiceToken((audience, scopes, onBehalfOf, organizationId) -> "service-token"),
            new GatewayCourseAiEnabledClient.CacheSettings(60, 1500, 3),
            clock, CourseCallOrganization.fixed(UUID.randomUUID()));
    return new Chain(instance, clock, responseSpec);
  }

  private static Object cohort(
      Boolean aiEnabled, String status, OffsetDateTime requestedAt) throws Exception {
    Class<?> type =
        Class.forName(
            "ar.edu.utn.frc.tup.piv.llm.adapter.out.http.GatewayCourseAiEnabledClient$CohortResponse");
    Constructor<?> constructor =
        type.getDeclaredConstructor(Boolean.class, String.class, OffsetDateTime.class);
    constructor.setAccessible(true);
    return constructor.newInstance(aiEnabled, status, requestedAt);
  }

  private static RestClientResponseException http(HttpStatus status) {
    return new RestClientResponseException(
        "boom", status.value(), status.getReasonPhrase(), null, new byte[0],
        StandardCharsets.UTF_8);
  }

  private static CalibrationPermission permission(Chain chain, Boolean aiEnabled, String status,
      OffsetDateTime requestedAt) throws Exception {
    when(chain.responseSpec().body(any(Class.class)))
        .thenAnswer(invocation -> cohort(aiEnabled, status, requestedAt));
    return chain.client().permissionOf(COHORT);
  }

  @Test
  void allowsWhenAiIsEnabled() throws Exception {
    assertThat(permission(chain(), true, "APPROVED", null))
        .isEqualTo(CalibrationPermission.ALLOWED);
  }

  @Test
  void allowsWhenAiIsEnabledEvenIfPendingWithoutRequest() throws Exception {
    assertThat(permission(chain(), true, "PENDING", null))
        .isEqualTo(CalibrationPermission.ALLOWED);
  }

  @Test
  void allowsWithAPendingRequest() throws Exception {
    assertThat(permission(chain(), false, "PENDING",
        OffsetDateTime.parse("2026-10-21T14:03:00Z")))
        .isEqualTo(CalibrationPermission.ALLOWED);
  }

  @Test
  void acceptsAnOffsetTimestamp() throws Exception {
    assertThat(permission(chain(), false, "PENDING",
        OffsetDateTime.parse("2026-10-21T11:03:00-03:00")))
        .isEqualTo(CalibrationPermission.ALLOWED);
  }

  @Test
  void deniesPendingWithoutARequest() throws Exception {
    assertThat(permission(chain(), false, "PENDING", null))
        .isEqualTo(CalibrationPermission.DENIED);
  }

  @Test
  void deniesAnApprovedCohortWithAStaleTimestamp() throws Exception {
    assertThat(permission(chain(), false, "APPROVED",
        OffsetDateTime.parse("2026-10-21T14:03:00Z")))
        .isEqualTo(CalibrationPermission.DENIED);
  }

  @Test
  void deniesWhenTheStatusIsMissing() throws Exception {
    assertThat(permission(chain(), false, null,
        OffsetDateTime.parse("2026-10-21T14:03:00Z")))
        .isEqualTo(CalibrationPermission.DENIED);
  }

  @Test
  void reportsAMissingCohort() {
    Chain chain = chain();
    when(chain.responseSpec().body(any(Class.class)))
        .thenThrow(http(HttpStatus.NOT_FOUND));

    assertThat(chain.client().permissionOf(COHORT))
        .isEqualTo(CalibrationPermission.NOT_FOUND);
  }

  @Test
  void aServerErrorIsUnavailable() {
    Chain chain = chain();
    when(chain.responseSpec().body(any(Class.class)))
        .thenThrow(http(HttpStatus.SERVICE_UNAVAILABLE));

    assertThat(chain.client().permissionOf(COHORT))
        .isEqualTo(CalibrationPermission.UNAVAILABLE);
  }

  @Test
  void aForbiddenResponseIsUnavailable() {
    Chain chain = chain();
    when(chain.responseSpec().body(any(Class.class)))
        .thenThrow(http(HttpStatus.FORBIDDEN));

    assertThat(chain.client().permissionOf(COHORT))
        .isEqualTo(CalibrationPermission.UNAVAILABLE);
  }

  @Test
  void aTimeoutIsUnavailable() {
    Chain chain = chain();
    when(chain.responseSpec().body(any(Class.class)))
        .thenThrow(new ResourceAccessException("timeout"));

    assertThat(chain.client().permissionOf(COHORT))
        .isEqualTo(CalibrationPermission.UNAVAILABLE);
  }

  @Test
  void anEmptyBodyIsUnavailable() {
    Chain chain = chain();
    when(chain.responseSpec().body(any(Class.class))).thenReturn(null);

    assertThat(chain.client().permissionOf(COHORT))
        .isEqualTo(CalibrationPermission.UNAVAILABLE);
  }

  @Test
  void cachesThePermissionForThreeSeconds() throws Exception {
    Chain chain = chain();
    when(chain.responseSpec().body(any(Class.class)))
        .thenAnswer(invocation -> cohort(false, "PENDING",
            OffsetDateTime.parse("2026-10-21T14:03:00Z")));

    assertThat(chain.client().permissionOf(COHORT)).isEqualTo(CalibrationPermission.ALLOWED);
    chain.clock().advanceSeconds(2);
    assertThat(chain.client().permissionOf(COHORT)).isEqualTo(CalibrationPermission.ALLOWED);
    verify(chain.responseSpec(), times(1)).body(any(Class.class));

    chain.clock().advanceSeconds(2);
    assertThat(chain.client().permissionOf(COHORT)).isEqualTo(CalibrationPermission.ALLOWED);
    verify(chain.responseSpec(), times(2)).body(any(Class.class));
  }

  @Test
  void neverReusesAPreviousPermissionAfterAFailure() throws Exception {
    Chain chain = chain();
    when(chain.responseSpec().body(any(Class.class)))
        .thenAnswer(invocation -> cohort(false, "PENDING",
            OffsetDateTime.parse("2026-10-21T14:03:00Z")))
        .thenThrow(http(HttpStatus.BAD_GATEWAY));

    assertThat(chain.client().permissionOf(COHORT)).isEqualTo(CalibrationPermission.ALLOWED);
    chain.clock().advanceSeconds(4);

    assertThat(chain.client().permissionOf(COHORT))
        .isEqualTo(CalibrationPermission.UNAVAILABLE);
    chain.clock().advanceSeconds(5);
    assertThat(chain.client().permissionOf(COHORT))
        .isEqualTo(CalibrationPermission.UNAVAILABLE);
    verify(chain.responseSpec(), times(2)).body(any(Class.class));
  }

  @Test
  void aiEnabledKeepsItsSixtySecondCacheWhileThePermissionRefreshes() throws Exception {
    Chain chain = chain();
    when(chain.responseSpec().body(any(Class.class)))
        .thenAnswer(invocation -> cohort(true, "APPROVED", null));

    assertThat(chain.client().findAiEnabled(COHORT)).contains(true);
    chain.clock().advanceSeconds(59);
    assertThat(chain.client().findAiEnabled(COHORT)).contains(true);
    verify(chain.responseSpec(), times(1)).body(any(Class.class));

    assertThat(chain.client().permissionOf(COHORT)).isEqualTo(CalibrationPermission.ALLOWED);
    verify(chain.responseSpec(), times(2)).body(any(Class.class));
  }

  @Test
  void aNullCohortIsUnavailableWithoutQuerying() {
    Chain chain = chain();

    assertThat(chain.client().permissionOf(null))
        .isEqualTo(CalibrationPermission.UNAVAILABLE);
    verify(chain.responseSpec(), times(0)).body(any(Class.class));
  }

  @Test
  void missingAiEnabledIsTreatedAsUnavailable() throws Exception {
    Chain chain = chain();
    when(chain.responseSpec().body(any(Class.class)))
        .thenAnswer(invocation -> cohort(null, "PENDING",
            OffsetDateTime.parse("2026-10-21T14:03:00Z")));

    assertThat(chain.client().permissionOf(COHORT))
        .isEqualTo(CalibrationPermission.UNAVAILABLE);
    assertThat(chain.client().findAiEnabled(COHORT)).isEmpty();
  }

  @Test
  void aNullFindAiEnabledStillReturnsEmpty() {
    Chain chain = chain();
    assertThat(chain.client().findAiEnabled(null)).isEqualTo(Optional.empty());
  }
}
