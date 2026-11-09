package ar.edu.utn.frc.tup.piv.llm.adapter.out.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort.Membership;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.lang.reflect.Constructor;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

class GatewayCoursesMembershipClientTest {

  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID USER = UUID.randomUUID();
  private static final UUID ORG = UUID.fromString("a0000000-0000-4000-8000-000000000001");
  private static final OrganizationServiceToken TOKENS =
      new OrganizationServiceToken((audience, scopes, onBehalfOf, organizationId) -> "service-token");
  private static final CallerIdentity CALLER =
      new CallerIdentity("workbench", USER, "req-1", "tp-1");

  private static Object membershipResponse(String role) throws Exception {
    Class<?> type =
        Class.forName(
            "ar.edu.utn.frc.tup.piv.llm.adapter.out.http.GatewayCoursesMembershipClient$MembershipResponse");
    Constructor<?> constructor = type.getDeclaredConstructor(String.class);
    constructor.setAccessible(true);
    return constructor.newInstance(role);
  }

  private static Chain chain() {
    RestClient client = mock(RestClient.class);
    RestClient.Builder builder = mock(RestClient.Builder.class);
    @SuppressWarnings("rawtypes")
    RestClient.RequestHeadersUriSpec uriSpec = mock(RestClient.RequestHeadersUriSpec.class);
    @SuppressWarnings("rawtypes")
    RestClient.RequestHeadersSpec headersSpec = mock(RestClient.RequestHeadersSpec.class);
    RestClient.ResponseSpec responseSpec = mock(RestClient.ResponseSpec.class);
    when(builder.baseUrl(anyString())).thenReturn(builder);
    when(builder.build()).thenReturn(client);
    when(client.get()).thenReturn(uriSpec);
    when(uriSpec.uri(anyString(), any(Object[].class))).thenReturn(headersSpec);
    when(headersSpec.headers(any())).thenReturn(headersSpec);
    when(headersSpec.accept(any(MediaType.class))).thenReturn(headersSpec);
    when(headersSpec.retrieve()).thenReturn(responseSpec);
    return new Chain(
        new GatewayCoursesMembershipClient(
            builder, "http://gateway", TOKENS, CourseCallOrganization.fixed(ORG)),
        uriSpec,
        headersSpec,
        responseSpec);
  }

  private record Chain(
      GatewayCoursesMembershipClient client,
      RestClient.RequestHeadersUriSpec<?> uriSpec,
      RestClient.RequestHeadersSpec<?> headersSpec,
      RestClient.ResponseSpec responseSpec) { }

  @Test
  void membershipReturnsTheActiveTeacherStatus() throws Exception {
    Chain chain = chain();
    when(chain.responseSpec().body(any(Class.class)))
        .thenAnswer(inv -> membershipResponse("PROFESSOR"));

    Membership membership = chain.client().membership(COURSE, USER, CALLER);

    assertThat(membership.isActiveCourseTeacher()).isTrue();
    assertThat(membership.role()).isEqualTo("PROFESSOR");
    assertCorrelation(chain, "service-token", "req-1", "tp-1");
  }

  @Test
  void membershipRequestsTheCourseTokenForTheOrganizationOfTheCohort() {
    RestClient.Builder builder = mock(RestClient.Builder.class);
    when(builder.baseUrl(anyString())).thenReturn(builder);
    when(builder.build()).thenReturn(mock(RestClient.class));
    java.util.List<String> requested = new java.util.ArrayList<>();
    GatewayCoursesMembershipClient client = new GatewayCoursesMembershipClient(
        builder, "http://gateway",
        new OrganizationServiceToken((audience, scopes, onBehalfOf, organizationId) -> {
          requested.add(audience + "|" + scopes + "|" + organizationId);
          return "issued-token";
        }),
        CourseCallOrganization.fixed(ORG));
    HttpHeaders sent = new HttpHeaders();

    ReflectionTestUtils.invokeMethod(client, "propagateCorrelation", sent, CALLER, ORG);

    assertThat(sent.getFirst(HttpHeaders.AUTHORIZATION)).isEqualTo("Bearer issued-token");
    assertThat(requested).containsExactly("course-service|[course.enrollment.read]|" + ORG);
  }

  @Test
  void membershipWithoutAnOrganizationNeverGetsAToken() {
    GatewayCoursesMembershipClient client = new GatewayCoursesMembershipClient(
        mock(RestClient.Builder.class, org.mockito.Mockito.RETURNS_SELF), "http://gateway", TOKENS,
        CourseCallOrganization.NONE);
    HttpHeaders sent = new HttpHeaders();

    assertThatThrownBy(
            () -> ReflectionTestUtils.invokeMethod(client, "propagateCorrelation", sent, CALLER, null))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext
            .OrganizationScopeUnavailableException.class);
    assertThat(sent.getFirst(HttpHeaders.AUTHORIZATION)).isNull();
  }

  @Test
  void missingOwnerAndRegistryFailureDoNotCallCourses() {
    RestClient http = mock(RestClient.class);
    RestClient.Builder builder = mock(RestClient.Builder.class);
    when(builder.baseUrl(anyString())).thenReturn(builder);
    when(builder.build()).thenReturn(http);
    GatewayCoursesMembershipClient missing = new GatewayCoursesMembershipClient(
        builder, "http://gateway", TOKENS, CourseCallOrganization.NONE);
    assertThatThrownBy(() -> missing.membership(COURSE, USER, CALLER))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext
            .OrganizationScopeUnavailableException.class);
    GatewayCoursesMembershipClient failed = new GatewayCoursesMembershipClient(
        builder, "http://gateway", TOKENS,
        new CourseCallOrganization(id -> { throw new IllegalStateException(); }));
    assertUnavailable(() -> failed.membership(COURSE, USER, CALLER));
    verify(http, org.mockito.Mockito.never()).get();
  }

  @Test
  void membershipPropagatesCorrelationAndDefaultRequestIdWhenMissing() throws Exception {
    Chain chain = chain();
    when(chain.responseSpec().body(any(Class.class)))
        .thenAnswer(inv -> membershipResponse("TEACHER"));
    CallerIdentity noTrace = new CallerIdentity("workbench", USER, null, "   ");

    chain.client().membership(COURSE, USER, noTrace);

    ArgumentCaptor<Consumer<HttpHeaders>> captor = ArgumentCaptor.forClass(Consumer.class);
    verify(chain.headersSpec()).headers(captor.capture());
    HttpHeaders sent = new HttpHeaders();
    captor.getValue().accept(sent);
    assertThat(sent.getFirst(HttpHeaders.AUTHORIZATION)).isEqualTo("Bearer service-token");
    assertThat(sent.getFirst("X-Request-Id")).isNotBlank();
    assertThat(sent.getFirst("traceparent")).isNull();
  }

  @Test
  void membershipPropagatesForANullCaller() throws Exception {
    Chain chain = chain();
    when(chain.responseSpec().body(any(Class.class)))
        .thenAnswer(inv -> membershipResponse("TEACHER"));

    chain.client().membership(COURSE, USER, null);

    ArgumentCaptor<Consumer<HttpHeaders>> captor = ArgumentCaptor.forClass(Consumer.class);
    verify(chain.headersSpec()).headers(captor.capture());
    HttpHeaders sent = new HttpHeaders();
    captor.getValue().accept(sent);
    assertThat(sent.getFirst(HttpHeaders.AUTHORIZATION)).isEqualTo("Bearer service-token");
    assertThat(sent.getFirst("X-Request-Id")).isNotBlank();
    assertThat(sent.getFirst("traceparent")).isNull();
  }

  @Test
  void membershipRejectsNullCourseOrUser() {
    Chain chain = chain();

    assertForbidden(() -> chain.client().membership(null, USER, CALLER));
    assertForbidden(() -> chain.client().membership(COURSE, null, CALLER));
  }

  @Test
  void membershipWithoutBodyHasNoRoleAndIsNotATeacher() {
    Chain chain = chain();
    when(chain.responseSpec().body(any(Class.class))).thenReturn(null);

    Membership membership = chain.client().membership(COURSE, USER, CALLER);

    assertThat(membership.role()).isNull();
    assertThat(membership.isActiveCourseTeacher()).isFalse();
  }

  @Test
  void aUserOutsideTheCohortComesBackWithoutRole() throws Exception {
    Chain chain = chain();
    when(chain.responseSpec().body(any(Class.class))).thenAnswer(inv -> membershipResponse(null));

    Membership membership = chain.client().membership(COURSE, USER, CALLER);

    assertThat(membership.role()).isNull();
    assertThat(membership.status()).isNull();
    assertThat(membership.isActiveGenerationTeacher()).isFalse();
  }

  @Test
  void aProfessorComesBackActive() throws Exception {
    Chain chain = chain();
    when(chain.responseSpec().body(any(Class.class)))
        .thenAnswer(inv -> membershipResponse("PROFESSOR"));

    Membership membership = chain.client().membership(COURSE, USER, CALLER);

    assertThat(membership.role()).isEqualTo("PROFESSOR");
    assertThat(membership.status()).isEqualTo("ACTIVE");
    assertThat(membership.isActiveGenerationTeacher()).isTrue();
  }

  @Test
  void membershipMapsANotFoundCohortToForbidden() {
    Chain chain = chain();
    doThrow(
            new RestClientResponseException(
                "missing", 404, "Not Found", new HttpHeaders(),
                "{\"error\":\"not_found\"}".getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8))
        .when(chain.responseSpec())
        .body(any(Class.class));

    assertThatThrownBy(() -> chain.client().membership(COURSE, USER, CALLER))
        .isInstanceOfSatisfying(
            CodedException.class,
            exception -> {
              assertThat(LlmErrorCode.statusOf(exception)).isEqualTo(HttpStatus.FORBIDDEN);
              assertThat(exception.params()).containsEntry("courseId", COURSE.toString());
              assertThat(exception.params()).doesNotContainKey("httpStatus");
            });
  }

  @Test
  void membershipMapsCoursesRejectingTheServiceToUnavailable() {
    for (int status : new int[] {401, 403}) {
      Chain chain = chain();
      doThrow(
              new RestClientResponseException(
                  "denied", status, "denied", new HttpHeaders(), new byte[0], StandardCharsets.UTF_8))
          .when(chain.responseSpec())
          .body(any(Class.class));

      assertUnavailable(() -> chain.client().membership(COURSE, USER, CALLER));
    }
  }

  @Test
  void membershipMapsOtherClientErrorsToForbidden() {
    Chain chain = chain();
    doThrow(
            new RestClientResponseException(
                "bad", 400, "Bad Request", new HttpHeaders(),
                "{\"error\":\"bad_request\"}".getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8))
        .when(chain.responseSpec())
        .body(any(Class.class));

    assertThatThrownBy(() -> chain.client().membership(COURSE, USER, CALLER))
        .isInstanceOfSatisfying(
            CodedException.class,
            exception -> {
              assertThat(LlmErrorCode.statusOf(exception)).isEqualTo(HttpStatus.FORBIDDEN);
              assertThat(exception.params()).containsEntry("courseId", COURSE.toString());
              assertThat(exception.params()).doesNotContainKey("httpStatus");
            });
  }

  @Test
  void membershipLogsOnlyTheTruncatedTitleOfAClientError() {
    Chain chain = chain();
    String longTitle = "t".repeat(300);
    String body = "{\"title\":\"" + longTitle + "\",\"detail\":\"dato-personal\"}";
    doThrow(
            new RestClientResponseException(
                "bad", 422, "Unprocessable", new HttpHeaders(),
                body.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8))
        .when(chain.responseSpec())
        .body(any(Class.class));
    Logger logger = (Logger) LoggerFactory.getLogger(GatewayCoursesMembershipClient.class);
    ListAppender<ILoggingEvent> appender = new ListAppender<>();
    appender.start();
    logger.addAppender(appender);
    try {
      assertThatThrownBy(() -> chain.client().membership(COURSE, USER, CALLER))
          .isInstanceOfSatisfying(
              CodedException.class,
              exception -> {
                assertThat(LlmErrorCode.statusOf(exception)).isEqualTo(HttpStatus.FORBIDDEN);
                assertThat(exception.params()).doesNotContainKey("httpStatus");
              });
    } finally {
      logger.detachAppender(appender);
    }

    assertThat(appender.list)
        .extracting(ILoggingEvent::getFormattedMessage)
        .anySatisfy(
            message -> {
              assertThat(message).contains("httpStatus=422").contains("... [truncated]");
              assertThat(message).doesNotContain(longTitle).doesNotContain("dato-personal");
            });
  }

  @Test
  void problemDetailTitleReadsTheTitleOfAValidProblemDetail() {
    assertThat(GatewayCoursesMembershipClient.problemDetailTitle("{\"title\":\"Not Found\"}"))
        .isEqualTo("Not Found");
  }

  @Test
  void problemDetailTitleRemovesLineBreaksAndTruncates() {
    String title = GatewayCoursesMembershipClient.problemDetailTitle(
        "{\"title\":\"a\\nb" + "c".repeat(200) + "\"}");

    assertThat(title).doesNotContain("\n").startsWith("a bc").endsWith("... [truncated]");
    assertThat(title.length())
        .isLessThanOrEqualTo(
            GatewayCoursesMembershipClient.MAX_LOG_TITLE_LENGTH + "... [truncated]".length());
  }

  @Test
  void problemDetailTitleIsNullWhenThereIsNothingUsable() {
    assertThat(GatewayCoursesMembershipClient.problemDetailTitle(null)).isNull();
    assertThat(GatewayCoursesMembershipClient.problemDetailTitle("  ")).isNull();
    assertThat(GatewayCoursesMembershipClient.problemDetailTitle("no es json {")).isNull();
    assertThat(GatewayCoursesMembershipClient.problemDetailTitle("{\"detail\":\"x\"}")).isNull();
    assertThat(GatewayCoursesMembershipClient.problemDetailTitle("{\"title\":null}")).isNull();
  }

  @Test
  void membershipMaps5xxToServiceUnavailable() {
    Chain chain = chain();
    doThrow(
            new RestClientResponseException(
                "down",
                503,
                "Service Unavailable",
                new HttpHeaders(),
                new byte[0],
                StandardCharsets.UTF_8))
        .when(chain.responseSpec())
        .body(any(Class.class));

    assertUnavailable(() -> chain.client().membership(COURSE, USER, CALLER));
  }

  @Test
  void membershipWrapsRuntimeFailuresAsUnavailable() {
    Chain chain = chain();
    doThrow(new RuntimeException("boom")).when(chain.responseSpec()).body(any(Class.class));

    assertUnavailable(() -> chain.client().membership(COURSE, USER, CALLER));
  }

  private static void assertCorrelation(
      Chain chain, String token, String requestId, String traceparent) {
    ArgumentCaptor<Consumer<HttpHeaders>> captor = ArgumentCaptor.forClass(Consumer.class);
    verify(chain.headersSpec()).headers(captor.capture());
    HttpHeaders sent = new HttpHeaders();
    captor.getValue().accept(sent);
    assertThat(sent.getFirst(HttpHeaders.AUTHORIZATION)).isEqualTo("Bearer " + token);
    assertThat(sent.getFirst("X-Request-Id")).isEqualTo(requestId);
    assertThat(sent.getFirst("traceparent")).isEqualTo(traceparent);
  }

  private static void assertForbidden(
      org.assertj.core.api.ThrowableAssert.ThrowingCallable callable) {
    assertThatThrownBy(callable)
        .isInstanceOfSatisfying(
            CodedException.class,
            exception -> assertThat(LlmErrorCode.statusOf(exception)).isEqualTo(HttpStatus.FORBIDDEN));
  }

  private static void assertUnavailable(
      org.assertj.core.api.ThrowableAssert.ThrowingCallable callable) {
    assertThatThrownBy(callable)
        .isInstanceOfSatisfying(
            CodedException.class,
            exception ->
                assertThat(LlmErrorCode.statusOf(exception)).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
  }
}
