package ar.edu.utn.frc.tup.piv.llm.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseOrganizationRegistry;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseOwnershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseOwnershipPort.Ownership;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

class CourseOrganizationGateFilterTest {

  private static final UUID TUP = TestOrganization.ID;
  private static final UUID UBA = UUID.fromString("00000000-0000-4000-8000-000000000002");
  private static final UUID COURSE = UUID.fromString("5a0c0000-0000-4000-8000-000000000001");
  private static final UUID OTHER_COURSE =
      UUID.fromString("5a0c0000-0000-4000-8000-000000000002");

  private CourseOrganizationRegistry registry;
  private CourseOwnershipPort ownership;
  private OrganizationScopeContext scope;
  private CourseOrganizationGateFilter filter;

  @BeforeEach
  void setUp() {
    registry = mock(CourseOrganizationRegistry.class);
    ownership = mock(CourseOwnershipPort.class);
    scope = new OrganizationScopeContext("on");
    filter = new CourseOrganizationGateFilter(
        provider(scope), provider(registry), provider(ownership), new ObjectMapper());
  }

  @AfterEach
  void clear() {
    RequestContextHolder.resetRequestAttributes();
  }

  @Test
  void personOfTheOwningOrganizationPasses() throws Exception {
    when(registry.find(COURSE)).thenReturn(Optional.of(TUP));

    var outcome = run(person("/api/llm/v1/courses/" + COURSE + "/rubrics", TUP));

    assertThat(outcome.response.getStatus()).isEqualTo(200);
    assertThat(outcome.passed).isTrue();
    verify(ownership, never()).verify(any(), any());
  }

  @Test
  void personOfAnotherOrganizationGetsTheUniformNotFound() throws Exception {
    when(registry.find(COURSE)).thenReturn(Optional.of(TUP));

    var outcome = run(person("/api/llm/courses/" + COURSE + "/active-calibration", UBA));

    assertThat(outcome.response.getStatus()).isEqualTo(404);
    assertThat(outcome.passed).isFalse();
    assertThat(outcome.response.getContentAsString()).contains("not_found");
    verify(registry, never()).claim(any(), any());
  }

  @Test
  void courseAgentSwitchAndAvailabilityStayInsideTheOwningOrganization() throws Exception {
    when(registry.find(COURSE)).thenReturn(Optional.of(TUP));

    for (String route : new String[] {"/agent", "/agent/availability"}) {
      String path = "/api/llm/courses/" + COURSE + route;
      var owner = run(person(path, TUP));
      var other = run(person(path, UBA));

      assertThat(owner.passed).as(route).isTrue();
      assertThat(other.passed).as(route).isFalse();
      assertThat(other.response.getStatus()).as(route).isEqualTo(404);
      assertThat(other.response.getContentAsString()).as(route).contains("not_found");
    }
    verify(registry, never()).claim(any(), any());
  }

  @Test
  void unknownCourseIsNotClaimedJustBecauseTheRequestNamesIt() throws Exception {
    when(registry.find(COURSE)).thenReturn(Optional.empty());
    when(ownership.verify(COURSE, UBA)).thenReturn(Ownership.NOT_OWNED);

    var outcome = run(person("/api/llm/admin/courses/" + COURSE + "/ai-budget", UBA));

    assertThat(outcome.response.getStatus()).isEqualTo(404);
    assertThat(outcome.passed).isFalse();
    verify(registry, never()).claim(any(), any());
  }

  @Test
  void unknownCourseConfirmedByCoursesIsRegisteredForItsOwner() throws Exception {
    when(registry.find(COURSE)).thenReturn(Optional.empty());
    when(ownership.verify(COURSE, UBA)).thenReturn(Ownership.OWNED);
    when(registry.claim(COURSE, UBA)).thenReturn(UBA);

    var outcome = run(person("/api/llm/admin/courses/" + COURSE + "/ai-budget", UBA));

    assertThat(outcome.passed).isTrue();
    verify(ownership).verify(COURSE, UBA);
    verify(registry).claim(COURSE, UBA);
  }

  @Test
  void aCoursesOutageDoesNotRegisterTheRequester() throws Exception {
    when(registry.find(COURSE)).thenReturn(Optional.empty());
    when(ownership.verify(COURSE, UBA)).thenReturn(Ownership.UNAVAILABLE);

    var outcome = run(person("/api/llm/courses/" + COURSE + "/rubrics", UBA));

    assertThat(outcome.response.getStatus()).isEqualTo(404);
    verify(registry, never()).claim(any(), any());
  }

  @Test
  void loserOfAClaimRaceIsRejected() throws Exception {
    when(registry.find(COURSE)).thenReturn(Optional.empty());
    when(ownership.verify(COURSE, UBA)).thenReturn(Ownership.OWNED);
    when(registry.claim(COURSE, UBA)).thenReturn(TUP);

    var outcome = run(person("/api/llm/courses/" + COURSE + "/rubrics", UBA));

    assertThat(outcome.response.getStatus()).isEqualTo(404);
  }

  @Test
  void courseQueryParameterIsGatedLikeThePath() throws Exception {
    when(registry.find(COURSE)).thenReturn(Optional.of(TUP));
    var request = person("/api/llm/rag/documents", UBA);
    request.setParameter("course_cohort_id", COURSE.toString());

    assertThat(run(request).response.getStatus()).isEqualTo(404);
  }

  @Test
  void courseInTheJsonBodyIsGatedLikeThePath() throws Exception {
    when(registry.find(COURSE)).thenReturn(Optional.of(TUP));
    var request = post(
        "/api/llm/tutor/conversations", UBA,
        "{\"course_cohort_id\":\"" + COURSE + "\",\"learner_id\":\"" + UUID.randomUUID() + "\"}");

    var outcome = run(request);

    assertThat(outcome.response.getStatus()).isEqualTo(404);
    assertThat(outcome.passed).isFalse();
  }

  @Test
  void bodyCourseConfirmedByCoursesPassesAndTheBodyIsStillReadable() throws Exception {
    when(registry.find(COURSE)).thenReturn(Optional.empty());
    when(ownership.verify(COURSE, UBA)).thenReturn(Ownership.OWNED);
    when(registry.claim(COURSE, UBA)).thenReturn(UBA);
    String body = "{\"course_cohort_id\":\"" + COURSE + "\",\"titulo\":\"tema\"}";
    var request = post("/api/llm/tutor/conversations", UBA, body);

    var outcome = run(request);

    assertThat(outcome.passed).isTrue();
    assertThat(outcome.chainRequest.getReader().readLine()).isEqualTo(body);
  }

  @Test
  void pathAndBodyCoursesMustBothBelongToTheCaller() throws Exception {
    when(registry.find(COURSE)).thenReturn(Optional.of(TUP));
    when(registry.find(OTHER_COURSE)).thenReturn(Optional.of(UBA));
    var request = post(
        "/api/llm/courses/" + COURSE + "/ai-setup", TUP,
        "{\"course_cohort_id\":\"" + OTHER_COURSE + "\"}");

    var outcome = run(request);

    assertThat(outcome.response.getStatus()).isEqualTo(404);
    verify(registry, never()).claim(any(), any());
  }

  @Test
  void serviceStatingTheOwningOrganizationPasses() throws Exception {
    when(registry.find(COURSE)).thenReturn(Optional.of(UBA));
    var request = service("/api/llm/courses/" + COURSE + "/pending-evaluations/count");
    request.setParameter("organization_id", UBA.toString());

    assertThat(run(request).passed).isTrue();
  }

  @Test
  void serviceStatingAnotherOrganizationGetsTheUniformNotFound() throws Exception {
    when(registry.find(COURSE)).thenReturn(Optional.of(TUP));
    var request = service("/api/llm/courses/" + COURSE + "/pending-evaluations/count");
    request.setParameter("organization_id", UBA.toString());

    assertThat(run(request).response.getStatus()).isEqualTo(404);
  }

  @Test
  void serviceWithoutOrganizationInheritsTheCourseOwnerInsteadOfTheDefault() throws Exception {
    when(registry.find(COURSE)).thenReturn(Optional.of(UBA));
    var request = service("/api/llm/v1/courses/" + COURSE + "/code-evaluations");
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

    var outcome = run(request);

    assertThat(outcome.passed).isTrue();
    assertThat(scope.requireOrganizationId()).isEqualTo(UBA);
  }

  @Test
  void serviceWithoutOrganizationOnAnUnknownCourseIsRejected() throws Exception {
    when(registry.find(COURSE)).thenReturn(Optional.empty());
    var request = service("/api/llm/v1/courses/" + COURSE + "/code-evaluations");
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

    assertThat(run(request).response.getStatus()).isEqualTo(404);
    assertThat(scope.organizationId()).isEmpty();
    assertThatThrownBy(scope::requireOrganizationId)
        .isInstanceOf(OrganizationScopeContext.OrganizationScopeUnavailableException.class);
    verify(registry, never()).claim(any(), any());
  }

  @Test
  void bodyWithoutACourseIsLeftForTheController() throws Exception {
    String body = "{\"titulo\":\"tema\"}";
    var request = post("/api/llm/tutor/conversations", UBA, body);

    var outcome = run(request);

    assertThat(outcome.passed).isTrue();
    assertThat(outcome.chainRequest.getReader().readLine()).isEqualTo(body);
    verify(registry, never()).find(any());
  }

  @Test
  void routesWithoutACourseAndPublicRoutesAreUntouched() throws Exception {
    assertThat(run(person("/api/llm/me/ai-budget", UBA)).passed).isTrue();
    assertThat(run(person("/api/llm/public/courses/" + COURSE + "/status", UBA)).passed).isTrue();
    verify(registry, never()).find(any());
  }

  @Test
  void modeOffStillRegistersAConfirmedOwnerWithoutBlocking() throws Exception {
    scope.setMultiOrgMode("off");
    when(registry.find(COURSE)).thenReturn(Optional.empty());
    when(ownership.verify(COURSE, UBA)).thenReturn(Ownership.OWNED);
    when(registry.claim(COURSE, UBA)).thenReturn(UBA);

    var outcome = run(person("/api/llm/courses/" + COURSE + "/rubrics", UBA));

    assertThat(outcome.passed).isTrue();
    verify(ownership).verify(COURSE, UBA);
    verify(registry).claim(COURSE, UBA);
  }

  @Test
  void modeOffDoesNotRejectARequestThatContradictsThePersistedOwner() throws Exception {
    scope.setMultiOrgMode("off");
    when(registry.find(COURSE)).thenReturn(Optional.of(TUP));

    var outcome = run(person("/api/llm/courses/" + COURSE + "/rubrics", UBA));

    assertThat(outcome.passed).isTrue();
    verify(ownership, never()).verify(any(), any());
  }

  @Test
  void modeOffPassesAnUnknownCourseWithoutAnAssertedOrganization() throws Exception {
    scope.setMultiOrgMode("off");
    when(registry.find(COURSE)).thenReturn(Optional.empty());

    var outcome = run(service("/api/llm/v1/courses/" + COURSE + "/code-evaluations"));

    assertThat(outcome.passed).isTrue();
    verify(registry, never()).claim(any(), any());
  }

  private Outcome run(MockHttpServletRequest request) throws Exception {
    var response = new MockHttpServletResponse();
    var chain = new MockFilterChain();
    filter.doFilter(request, response, chain);
    return new Outcome(
        response,
        chain.getRequest() != null,
        (jakarta.servlet.http.HttpServletRequest) chain.getRequest());
  }

  private MockHttpServletRequest person(String path, UUID organization) {
    var request = new MockHttpServletRequest("GET", path);
    request.setRequestURI(path);
    request.addHeader(IdentityHeaders.PRINCIPAL_TYPE, "user");
    request.addHeader(IdentityHeaders.USER_ID, "00000000-0000-4000-8000-000000000101");
    request.addHeader(IdentityHeaders.ORGANIZATION_ID, organization.toString());
    return request;
  }

  private MockHttpServletRequest post(String path, UUID organization, String body) {
    var request = new MockHttpServletRequest("POST", path);
    request.setRequestURI(path);
    request.setContentType("application/json");
    request.setContent(body.getBytes(StandardCharsets.UTF_8));
    request.addHeader(IdentityHeaders.PRINCIPAL_TYPE, "user");
    request.addHeader(IdentityHeaders.USER_ID, "00000000-0000-4000-8000-000000000101");
    request.addHeader(IdentityHeaders.ORGANIZATION_ID, organization.toString());
    return request;
  }

  private MockHttpServletRequest service(String path) {
    var request = new MockHttpServletRequest("GET", path);
    request.setRequestURI(path);
    request.addHeader(IdentityHeaders.PRINCIPAL_TYPE, "service");
    request.addHeader(IdentityHeaders.SERVICE_ID, "course-service");
    return request;
  }

  @SuppressWarnings("unchecked")
  private static <T> ObjectProvider<T> provider(T value) {
    ObjectProvider<T> provider = mock(ObjectProvider.class);
    when(provider.getIfAvailable()).thenReturn(value);
    return provider;
  }

  private record Outcome(
      MockHttpServletResponse response,
      boolean passed,
      jakarta.servlet.http.HttpServletRequest chainRequest) { }
}
