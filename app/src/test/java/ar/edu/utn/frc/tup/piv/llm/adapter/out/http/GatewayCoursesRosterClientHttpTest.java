package ar.edu.utn.frc.tup.piv.llm.adapter.out.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntFunction;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.RestClient;

/**
 * El cliente contra un servidor HTTP real con la forma que courses-service publica
 * (`tpi-course` develop, operación getCourseCohortParticipants), en vez de mocks.
 */
class GatewayCoursesRosterClientHttpTest {

  private static final UUID COHORT = UUID.randomUUID();
  private static final UUID ORGANIZATION =
      UUID.fromString("a0000000-0000-4000-8000-000000000001");
  private static final String TRACEPARENT = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
  private static final CallerIdentity CALLER =
      new CallerIdentity("backoffice-service", UUID.randomUUID(), "req-1", TRACEPARENT);

  private HttpServer server;
  private GatewayCoursesRosterClient client;
  private final List<String> requests = new CopyOnWriteArrayList<>();
  private final AtomicReference<String> authorization = new AtomicReference<>();
  private final AtomicReference<String> requestId = new AtomicReference<>();
  private final AtomicReference<String> traceparent = new AtomicReference<>();
  private volatile int status = 200;
  private volatile IntFunction<String> pages = page -> null;
  private volatile String cohortDetails;

  @BeforeEach
  void startServer() throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/",
        exchange -> {
          String uri = exchange.getRequestURI().toString();
          requests.add(uri);
          authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
          requestId.set(exchange.getRequestHeaders().getFirst("X-Request-Id"));
          traceparent.set(exchange.getRequestHeaders().getFirst("traceparent"));
          int page = uri.contains("page=") ? Integer.parseInt(uri.replaceAll(".*[?&]page=(\\d+).*", "$1")) : -1;
          String body = page < 0 ? cohortDetails : pages.apply(page);
          byte[] payload = body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(status, payload.length == 0 ? -1 : payload.length);
          if (payload.length > 0) {
            exchange.getResponseBody().write(payload);
          }
          exchange.close();
        });
    server.start();
    client = clientWith("service-token");
  }

  @AfterEach
  void stopServer() {
    server.stop(0);
  }

  private GatewayCoursesRosterClient clientWith(String token) {
    return new GatewayCoursesRosterClient(
        RestClient.builder(),
        "http://127.0.0.1:" + server.getAddress().getPort(),
        new OrganizationServiceToken((audience, scopes, onBehalfOf, organizationId) -> token),
        30, 5000, java.time.Clock.systemUTC(),
        CourseCallOrganization.fixed(ORGANIZATION));
  }

  private static String participant(UUID user, String role) {
    String userJson = user == null ? "null" : "\"" + user + "\"";
    return "{\"id\":\"" + UUID.randomUUID() + "\",\"user_id\":" + userJson
        + ",\"first_name\":\"Ana\",\"last_name\":\"Pérez\",\"email\":\"ana@example.com\","
        + "\"role\":\"" + role + "\",\"status\":\"VALIDATED\"}";
  }

  private static String page(Integer totalPages, String... participants) {
    return pageAt(0, totalPages, participants);
  }

  private static String pageAt(Integer index, Integer totalPages, String... participants) {
    return "{\"content\":[" + String.join(",", participants) + "],\"size\":100"
        + (index == null ? "" : ",\"page\":" + index)
        + (totalPages == null ? "" : ",\"total_pages\":" + totalPages) + "}";
  }

  @Test
  void missingOwnerAndRegistryFailureDoNotCallCourses() {
    GatewayCoursesRosterClient missing = new GatewayCoursesRosterClient(
        RestClient.builder(), "http://127.0.0.1:" + server.getAddress().getPort(),
        new OrganizationServiceToken((audience, scopes, behalf, org) -> "token"),
        30, 5000, Clock.systemUTC(), CourseCallOrganization.NONE);
    assertThatThrownBy(() -> missing.rolesOf(COHORT, CALLER))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext
            .OrganizationScopeUnavailableException.class);
    assertThatThrownBy(() -> missing.courseName(COHORT, CALLER))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext
            .OrganizationScopeUnavailableException.class);
    GatewayCoursesRosterClient failed = new GatewayCoursesRosterClient(
        RestClient.builder(), "http://127.0.0.1:" + server.getAddress().getPort(),
        new OrganizationServiceToken((audience, scopes, behalf, org) -> "token"),
        30, 5000, Clock.systemUTC(),
        new CourseCallOrganization(id -> { throw new IllegalStateException(); }));
    assertThatThrownBy(() -> failed.rolesOf(COHORT, CALLER))
        .isInstanceOfSatisfying(CodedException.class,
            ex -> assertThat(LlmErrorCode.statusOf(ex)).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
    assertThat(requests).isEmpty();
  }

  @Test
  void readsTheRolesWithTheServiceTokenAndTraceAndNothingPersonal() {
    UUID student = UUID.randomUUID();
    UUID teacher = UUID.randomUUID();
    pages = p -> page(1, participant(student, "STUDENT"), participant(teacher, "PROFESSOR_READ_ONLY"),
        participant(null, "STUDENT"));

    Map<UUID, String> roles = client.rolesOf(COHORT, CALLER);

    assertThat(roles).containsOnly(Map.entry(student, "STUDENT"), Map.entry(teacher, "PROFESSOR_READ_ONLY"));
    assertThat(requests)
        .containsExactly("/api/course/course-cohorts/" + COHORT
            + "/participants?page=0&size=100&organization_id=" + ORGANIZATION);
    assertThat(authorization.get()).isEqualTo("Bearer service-token");
    assertThat(requestId.get()).isEqualTo("req-1");
    assertThat(traceparent.get()).isEqualTo(TRACEPARENT);
  }

  @Test
  void readsNamesOnlyDuringTheReportAndUsesTheCohortDisplayName() {
    UUID student = UUID.randomUUID();
    String first = participant(student, "STUDENT").replace("{", "{\"full_name\":\"Ana Pérez\",");
    String renamed = first.replace("Ana Pérez", "Ana Ríos");
    cohortDetails = "{\"course_base_name\":\"Programación\",\"status\":\"ACTIVE\","
        + "\"settings\":{\"displayName\":\"Turno tarde\"}}";
    pages = ignored -> page(1, first);

    var report = client.reportDirectory(COHORT, CALLER);
    assertThat(report.roles()).containsOnly(Map.entry(student, "STUDENT"));
    assertThat(report.names()).containsOnly(Map.entry(student, "Ana Pérez"));
    assertThat(requests).hasSize(1);
    pages = ignored -> page(1, renamed);
    assertThat(client.students(COHORT, CALLER).get(student))
        .isEqualTo(new ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseRosterPort.Student("Ana Ríos", true));
    assertThat(client.courseName(COHORT, CALLER)).isEqualTo("Turno tarde");
    assertThat(requests.getLast()).isEqualTo("/api/course/course-cohorts/" + COHORT + "?organization_id=" + ORGANIZATION);
    assertThat(authorization.get()).isEqualTo("Bearer service-token");
    assertThat(traceparent.get()).isEqualTo(TRACEPARENT);
  }

  @Test
  void statesTheOrganizationOfTheCourseOnEveryPageRequest() {
    UUID organization = UUID.randomUUID();
    GatewayCoursesRosterClient stating = new GatewayCoursesRosterClient(
        RestClient.builder(),
        "http://127.0.0.1:" + server.getAddress().getPort(),
        new OrganizationServiceToken((audience, scopes, onBehalfOf, organizationId) -> "service-token"),
        30,
        5000,
        Clock.systemUTC(),
        CourseCallOrganization.fixed(organization));
    pages = p -> page(1, participant(UUID.randomUUID(), "STUDENT"));

    stating.rolesOf(COHORT, CALLER);

    assertThat(requests).containsExactly("/api/course/course-cohorts/" + COHORT
        + "/participants?page=0&size=100&organization_id=" + organization);
  }

  @Test
  void walksEveryPageOfTheCohortOnce() {
    UUID first = UUID.randomUUID();
    UUID last = UUID.randomUUID();
    pages = p -> p == 0 ? pageAt(p, 3, participant(first, "STUDENT"))
        : pageAt(p, 3, participant(p == 2 ? last : UUID.randomUUID(), "GESTOR"));

    Map<UUID, String> roles = client.reportRoles(COHORT, CALLER);

    assertThat(requests).hasSize(3);
    assertThat(roles).hasSize(3).containsEntry(first, "STUDENT").containsEntry(last, "GESTOR");
  }

  @Test
  void aCompleteReportAcceptsAnOmittedPageIndex() {
    UUID first = UUID.randomUUID();
    UUID second = UUID.randomUUID();
    pages = p -> pageAt(null, 2, participant(p == 0 ? first : second, "STUDENT"));

    assertThat(client.reportRoles(COHORT, CALLER))
        .containsOnly(Map.entry(first, "STUDENT"), Map.entry(second, "STUDENT"));
    assertThat(requests).hasSize(2);
  }

  @Test
  void aCompleteReportRejectsAnIncorrectPageIndex() {
    pages = p -> page(2, participant(UUID.randomUUID(), "STUDENT"));

    assertThatThrownBy(() -> client.reportRoles(COHORT, CALLER))
        .isInstanceOfSatisfying(CodedException.class,
            unavailable -> assertThat(LlmErrorCode.statusOf(unavailable)).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
    assertThat(requests).hasSize(2);
    assertThat(client.cachedCohorts()).isZero();
  }

  @Test
  void withoutTotalPagesAShortPageIsTheLast() {
    pages = p -> page(null, participant(UUID.randomUUID(), "STUDENT"));

    assertThat(client.rolesOf(COHORT, CALLER)).hasSize(1);
    assertThat(requests).hasSize(1);
  }

  @Test
  void aPaginationThatNeverEndsIsCut() {
    pages = p -> page(Integer.MAX_VALUE, participant(UUID.randomUUID(), "STUDENT"));

    assertThat(client.rolesOf(COHORT, CALLER)).hasSize(100);
    assertThat(requests).hasSize(100);
    assertThatThrownBy(() -> client.reportRoles(COHORT, CALLER))
        .isInstanceOfSatisfying(CodedException.class,
            unavailable -> assertThat(LlmErrorCode.statusOf(unavailable)).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
  }

  @Test
  void aReportRetriesAnIncompleteRosterWithoutWaitingForTheCache() {
    pages = p -> p == 0 ? page(2, participant(UUID.randomUUID(), "STUDENT")) : null;
    assertThatThrownBy(() -> client.reportRoles(COHORT, CALLER)).isInstanceOf(CodedException.class);
    assertThat(client.cachedCohorts()).isZero();
    UUID recovered = UUID.randomUUID();
    pages = p -> page(1, participant(recovered, "STUDENT"));

    assertThat(client.reportRoles(COHORT, CALLER)).containsOnly(Map.entry(recovered, "STUDENT"));
    assertThat(requests).hasSize(3);
  }

  @Test
  void aCompleteReportFollowsValidPagesBeyondTheLegacyLimit() {
    pages = p -> pageAt(p, 101, participant(UUID.randomUUID(), "STUDENT"));

    assertThat(client.reportRoles(COHORT, CALLER)).hasSize(101);
    assertThat(requests).hasSize(101);
  }

  @Test
  void studentRecordsRequireAnActiveCohortAndAValidatedEnrollmentWithoutActiveStaffRole() {
    UUID enrolled = UUID.randomUUID();
    UUID withdrawn = UUID.randomUUID();
    UUID staff = UUID.randomUUID();
    pages = p -> page(1, participant(enrolled, "STUDENT"),
        participant(withdrawn, "STUDENT").replace("VALIDATED", "WITHDRAWN"),
        participant(staff, "STUDENT"), participant(staff, "PROFESSOR").replace("VALIDATED", "ACTIVE"));
    cohortDetails = "{\"status\":\"ACTIVE\"}";

    var students = client.students(COHORT, CALLER);
    assertThat(students.get(enrolled).active()).isTrue();
    assertThat(students.get(withdrawn).active()).isFalse();
    assertThat(students.get(staff).active()).isFalse();

    cohortDetails = "{\"status\":\"DRAFT\"}";
    assertThat(client.students(COHORT, CALLER).get(enrolled).active()).isFalse();
  }

  @Test
  void anEmptyBodyHasNoRoles() {
    pages = p -> "{}";

    assertThat(client.rolesOf(COHORT, CALLER)).isEmpty();
  }

  @Test
  void aResponseWithoutBodyHasNoRoles() {
    pages = p -> null;

    assertThat(client.rolesOf(COHORT, CALLER)).isEmpty();
  }

  @Test
  void aParticipantWithoutRoleIsSkipped() {
    UUID student = UUID.randomUUID();
    pages = p -> page(1, participant(student, "STUDENT"), participant(UUID.randomUUID(), " "),
        "{\"user_id\":\"" + UUID.randomUUID() + "\"}");

    assertThat(client.rolesOf(COHORT, CALLER)).containsOnlyKeys(student);
  }

  @Test
  void aCallerWithoutRequestIdOrTraceGetsAGeneratedRequestIdOnly() {
    pages = p -> page(1);

    client.rolesOf(COHORT, new CallerIdentity("svc", UUID.randomUUID(), null, " "));

    assertThat(requestId.get()).isNotBlank();
    assertThat(traceparent.get()).isNull();
  }

  @Test
  void theIssuedTokenIsUsedAndARequestIdIsGenerated() {
    pages = p -> page(1);

    clientWith("issued-token").rolesOf(COHORT, null);

    assertThat(authorization.get()).isEqualTo("Bearer issued-token");
    assertThat(requestId.get()).isNotBlank();
    assertThat(traceparent.get()).isNull();
  }

  @Test
  void anInactiveOrMissingCohortHasNoRoles() {
    status = 404;

    assertThat(client.rolesOf(COHORT, CALLER)).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(ints = {401, 403})
  void coursesRejectingTheServiceIsUnavailable(int rejected) {
    status = rejected;

    assertThatThrownBy(() -> client.rolesOf(COHORT, CALLER))
        .isInstanceOfSatisfying(
            CodedException.class,
            e -> {
              assertThat(LlmErrorCode.statusOf(e)).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
              assertThat(e.code()).isEqualTo("BAD_GATEWAY");
              assertThat(e.params()).containsEntry("dependency", "courses");
            });
  }

  @ParameterizedTest
  @ValueSource(ints = {400, 429, 500, 503})
  void anyOtherFailureIsUnavailableNotAnEmptyRoster(int failed) {
    status = failed;

    assertThatThrownBy(() -> client.rolesOf(COHORT, CALLER))
        .isInstanceOfSatisfying(
            CodedException.class,
            e -> {
              assertThat(LlmErrorCode.statusOf(e)).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
              assertThat(e.code()).isEqualTo("SERVICE_UNAVAILABLE");
            });
  }

  @Test
  void aCoursesThatDoesNotAnswerWithinTheTimeoutIsUnavailable() {
    pages = page -> {
      try {
        Thread.sleep(1500);
      } catch (InterruptedException interrupted) {
        Thread.currentThread().interrupt();
      }
      return null;
    };
    GatewayCoursesRosterClient bounded = new GatewayCoursesRosterClient(
        RestClient.builder(),
        "http://127.0.0.1:" + server.getAddress().getPort(),
        new OrganizationServiceToken((audience, scopes, onBehalfOf, organizationId) -> "service-token"),
        30,
        200,
        Clock.systemUTC(), CourseCallOrganization.fixed(ORGANIZATION));
    Instant started = Instant.now();

    assertThatThrownBy(() -> bounded.rolesOf(COHORT, CALLER))
        .isInstanceOfSatisfying(
            CodedException.class,
            e -> assertThat(LlmErrorCode.statusOf(e)).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
    assertThat(Duration.between(started, Instant.now())).isLessThan(Duration.ofMillis(1200));
  }

  @Test
  void anUnreachableCoursesIsUnavailable() {
    server.stop(0);

    assertThatThrownBy(() -> client.rolesOf(COHORT, CALLER))
        .isInstanceOfSatisfying(
            CodedException.class,
            e -> assertThat(LlmErrorCode.statusOf(e)).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
  }

  private GatewayCoursesRosterClient cachingClient(MutableClock clock) {
    return new GatewayCoursesRosterClient(
        RestClient.builder(),
        "http://127.0.0.1:" + server.getAddress().getPort(),
        new OrganizationServiceToken((audience, scopes, onBehalfOf, organizationId) -> "service-token"),
        30, 5000,
        clock,
        CourseCallOrganization.fixed(ORGANIZATION));
  }

  @Test
  void aCohortReadWithinTheTtlComesFromTheCache() {
    UUID student = UUID.randomUUID();
    pages = p -> page(1, participant(student, "STUDENT"));
    MutableClock clock = new MutableClock();
    GatewayCoursesRosterClient cached = cachingClient(clock);

    cached.rolesOf(COHORT, CALLER);
    clock.advance(Duration.ofSeconds(29));

    assertThat(cached.rolesOf(COHORT, CALLER)).containsOnly(Map.entry(student, "STUDENT"));
    assertThat(requests).hasSize(1);
  }

  @Test
  void anExpiredRosterIsReadAgain() {
    UUID before = UUID.randomUUID();
    UUID after = UUID.randomUUID();
    pages = p -> page(1, participant(before, "STUDENT"));
    MutableClock clock = new MutableClock();
    GatewayCoursesRosterClient cached = cachingClient(clock);

    cached.rolesOf(COHORT, CALLER);
    pages = p -> page(1, participant(after, "TEACHER"));
    clock.advance(Duration.ofSeconds(30));

    assertThat(cached.rolesOf(COHORT, CALLER)).containsOnly(Map.entry(after, "TEACHER"));
    assertThat(requests).hasSize(2);
  }

  @Test
  void aFailureIsNotCachedSoTheNextRequestAsksAgain() {
    status = 503;
    MutableClock clock = new MutableClock();
    GatewayCoursesRosterClient cached = cachingClient(clock);

    assertThatThrownBy(() -> cached.rolesOf(COHORT, CALLER)).isInstanceOf(CodedException.class);
    int afterFailure = requests.size();
    status = 200;
    pages = p -> page(1, participant(UUID.randomUUID(), "STUDENT"));

    assertThat(cached.rolesOf(COHORT, CALLER)).hasSize(1);
    assertThat(requests).hasSize(afterFailure + 1);
  }

  @Test
  void anInactiveCohortIsCachedAsEmpty() {
    status = 404;
    GatewayCoursesRosterClient cached = cachingClient(new MutableClock());

    assertThat(cached.rolesOf(COHORT, CALLER)).isEmpty();
    assertThat(cached.rolesOf(COHORT, CALLER)).isEmpty();
    assertThat(requests).hasSize(1);
  }

  @Test
  void concurrentRequestsForTheSameCohortReadCoursesOnce() throws Exception {
    pages = p -> {
      try {
        Thread.sleep(100);
      } catch (InterruptedException interrupted) {
        Thread.currentThread().interrupt();
      }
      return page(1, participant(UUID.randomUUID(), "STUDENT"));
    };
    GatewayCoursesRosterClient cached = cachingClient(new MutableClock());

    try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
      List<Future<Map<UUID, String>>> reads = new ArrayList<>();
      for (int i = 0; i < 4; i++) {
        reads.add(pool.submit(() -> cached.rolesOf(COHORT, CALLER)));
      }
      for (Future<Map<UUID, String>> read : reads) {
        assertThat(read.get()).hasSize(1);
      }
    }
    assertThat(requests).hasSize(1);
  }

  @Test
  void aFullCacheDropsExpiredEntriesFirstAndThenOneEntry() {
    status = 404;
    MutableClock clock = new MutableClock();
    GatewayCoursesRosterClient cached = cachingClient(clock);
    for (int i = 0; i < 1000; i++) {
      cached.rolesOf(UUID.randomUUID(), CALLER);
    }

    cached.rolesOf(UUID.randomUUID(), CALLER);
    assertThat(cached.cachedCohorts()).isEqualTo(1000);

    clock.advance(Duration.ofSeconds(30));
    cached.rolesOf(UUID.randomUUID(), CALLER);
    assertThat(cached.cachedCohorts()).isEqualTo(1);
  }

  /** Reloj que solo avanza cuando la prueba lo pide. */
  private static final class MutableClock extends Clock {
    private Instant now = Instant.parse("2026-10-25T12:00:00Z");

    void advance(Duration step) {
      now = now.plus(step);
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return now;
    }
  }

  @Test
  void theGroupsOfEachStudentComeFromTheSameCachedRead() {
    UUID student = UUID.randomUUID();
    UUID alone = UUID.randomUUID();
    UUID main = UUID.randomUUID();
    UUID extra = UUID.randomUUID();
    String withGroups = participant(student, "STUDENT").replace("\"status\":\"VALIDATED\"}",
        "\"status\":\"VALIDATED\",\"group_id\":\"" + main + "\",\"groups\":[{\"id\":\"" + main
            + "\"},{\"id\":\"" + extra + "\"},{\"name\":\"sin id\"}]}");
    String noRole = "{\"user_id\":\"" + alone + "\",\"groups\":[{\"id\":\"" + extra + "\"}]}";
    pages = p -> page(1, withGroups, noRole);

    assertThat(client.groupsOf(COHORT, student, CALLER)).containsExactlyInAnyOrder(main, extra);
    assertThat(client.groupsOf(COHORT, alone, CALLER)).containsExactly(extra);
    assertThat(client.groupsOf(COHORT, UUID.randomUUID(), CALLER)).isEmpty();
    assertThat(client.rolesOf(COHORT, CALLER)).containsOnlyKeys(student);
    assertThat(requests).hasSize(1);
  }
}
