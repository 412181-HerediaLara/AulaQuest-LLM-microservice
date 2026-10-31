package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.JdbcCourseConsumptionQueries;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort.Membership;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseOwnershipPort;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.web.util.UriComponentsBuilder;

/** HTTP de red y PostgreSQL reales; Courses es un doble, no una E2E de plataforma. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "llm.credentials.master-key=MDEyMzQ1Njc4OTAxMjM0NTY3ODkwMTIzNDU2Nzg5MDE=",
    "llm.scheduling.enabled=false", "spring.task.scheduling.enabled=false",
    "app.jwks-refresh-ms=3600000", "llm.calibrations.dispatch-delay-ms=3600000",
    "llm.calibrations.verification-poll-ms=3600000", "llm.evaluations.resume-delay-ms=3600000",
    "llm.evaluation.deferred-retry.delay-ms=3600000",
    "llm.evaluation.deferred-retry.initial-delay-ms=3600000",
    "llm.shadow.enabled=false", "llm.shadow.dispatch-delay-ms=3600000",
    "llm.rag.worker-delay-ms=3600000", "llm.rag.worker-heartbeat-ms=3600000",
    "llm.rag.worker-initial-delay-ms=3600000", "llm.moderation.queue.poll-delay-ms=3600000",
    "llm.moderation.policy.refresh-enabled=false", "llm.provider.fake.enabled=true",
    "llm.consumption.async-persist=false"
})
abstract class AbstractCourseReportingHttpIT extends AbstractIntegrationIT {
  protected static final String FROM = "2024-10-01";
  protected static final String TO = "2024-10-03";
  protected static final String TRACE = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
  protected static final Membership EDITOR = new Membership("PROFESSOR", "ACTIVE", true, true);
  protected final TestRestTemplate http;
  protected UUID course;
  protected UUID otherCourse;
  protected UUID teacher;
  protected UUID student;
  protected String requestId;
  protected final Map<String, Membership> grants = new ConcurrentHashMap<>();

  @MockitoBean protected CourseMembershipPort memberships;
  @MockitoBean protected CourseOwnershipPort ownership;
  @MockitoSpyBean protected AuditRepository audit;
  @MockitoSpyBean protected JdbcCourseConsumptionQueries queries;

  protected AbstractCourseReportingHttpIT(TestRestTemplate httpParam) {
    http = httpParam;
    // Una respuesta 503 representa un pedido: el cliente de prueba no debe reintentarlo solo.
    var transport = new SimpleClientHttpRequestFactory();
    transport.setConnectTimeout(5000);
    transport.setReadTimeout(10000);
    http.getRestTemplate().setRequestFactory(transport);
  }

  @BeforeEach
  void isolateReportingScenario() {
    course = UUID.randomUUID();
    otherCourse = UUID.randomUUID();
    teacher = UUID.randomUUID();
    student = UUID.randomUUID();
    requestId = UUID.randomUUID().toString();
    grants.clear();
    doAnswer(call -> TestOrganization.ID.equals(call.getArgument(1))
        ? CourseOwnershipPort.Ownership.OWNED
        : CourseOwnershipPort.Ownership.NOT_OWNED)
        .when(ownership).verify(any(), any());
    grant(course, teacher, EDITOR);
    grant(course, student, new Membership("STUDENT", "ACTIVE", true, false));
    doAnswer(call -> grants.getOrDefault(call.getArgument(0) + ":" + call.getArgument(1),
        new Membership("OBSERVER", "ACTIVE", true, false)))
        .when(memberships).membership(any(), any(), any());
  }

  protected void grant(UUID cohort, UUID user, Membership membership) {
    grants.put(cohort + ":" + user, membership);
  }

  protected String base() {
    return "/api/llm/courses/" + course + "/ai-consumption";
  }

  protected String budget() {
    return "/api/llm/courses/" + course + "/ai-budget";
  }

  protected HttpHeaders identity(UUID user, String roles) {
    var headers = new HttpHeaders();
    headers.set("X-Principal-Type", "user");
    headers.set("X-User-Id", user.toString());
    headers.set("X-User-Roles", roles);
    headers.set("X-Organization-Id", TestOrganization.ID.toString());
    headers.set("X-Request-Id", requestId);
    headers.set("traceparent", TRACE);
    headers.setContentType(MediaType.APPLICATION_JSON);
    return headers;
  }

  protected HttpHeaders teacherHeaders() {
    return identity(teacher, "PROFESSOR");
  }

  protected Map<String, String> dates() {
    return Map.of("from", FROM, "to", TO);
  }

  protected ResponseEntity<String> get(String path, HttpHeaders headers, Map<String, String> parameters) {
    var uri = UriComponentsBuilder.fromPath(path);
    parameters.forEach(uri::queryParam);
    return http.exchange(uri.build().encode().toUriString(), HttpMethod.GET,
        new HttpEntity<>(headers), String.class);
  }

  protected JsonNode report(String suffix, Map<String, String> parameters) throws Exception {
    return body(get(base() + suffix, teacherHeaders(), parameters), 200);
  }

  protected JsonNode report(String suffix) throws Exception {
    var parameters = new java.util.HashMap<>(dates());
    if ("/timeseries".equals(suffix)) {
      parameters.put("granularity", "day");
    }
    return report(suffix, parameters);
  }

  protected ResponseEntity<String> write(String path, HttpMethod method, HttpHeaders headers, JsonNode value) {
    return http.exchange(path, method, new HttpEntity<>(value.toString(), headers), String.class);
  }

  protected JsonNode body(ResponseEntity<String> response, int expected) throws Exception {
    assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(expected);
    assertThat(response.getHeaders().getFirst("X-Request-Id")).isEqualTo(requestId);
    return json.readTree(response.getBody());
  }

  protected void add(ReportingAttempt attempt) {
    jdbc.update("insert into llm.ai_call_log (occurred_at,function_key,provider,model,domain,course_cohort_id,"
        + "user_id,course_ai_enabled,input_tokens,output_tokens,cost_usd,latency_ms,outcome,attempts,"
        + "credential_id,credential_scope) values (?,'TUTOR',?,'synthetic-http',?,?,?,?,?,?,?,100,?,1,"
        + "?,?::llm.provider_credential_scope)", Timestamp.from(attempt.at()), attempt.provider(),
        attempt.domain(), attempt.course(), student, attempt.enabled(), attempt.input(), attempt.output(),
        attempt.cost() == null ? null : new BigDecimal(attempt.cost()), attempt.outcome(),
        UUID.randomUUID(), attempt.scope());
  }

  protected ReportingAttempt attempt(String instant) {
    return new ReportingAttempt(Instant.parse(instant), course, "fake", "tutor", "GLOBAL",
        true, 100, 20, "0.10000000", "OK");
  }

  protected long audits(String action) {
    return jdbc.queryForObject("select count(*) from llm.audit_events where resource_id=? and action=?",
        Long.class, course, action);
  }

  protected void assertCost(JsonNode node, String expected) {
    assertThat(node.path("cost_usd").isTextual()).isTrue();
    assertThat(new BigDecimal(node.path("cost_usd").asText())).isEqualByComparingTo(expected);
  }
}
