package ar.edu.utn.frc.tup.piv.llm.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseOrganizationRegistry;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.ObjectMapper;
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

  private CourseOrganizationRegistry registry;
  private OrganizationScopeContext scope;
  private CourseOrganizationGateFilter filter;

  @BeforeEach
  void setUp() {
    registry = mock(CourseOrganizationRegistry.class);
    scope = new OrganizationScopeContext("on");
    filter = new CourseOrganizationGateFilter(provider(scope), provider(registry), new ObjectMapper());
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
  void firstOrganizationToTouchAnUnknownCourseOwnsIt() throws Exception {
    when(registry.find(COURSE)).thenReturn(Optional.empty());
    when(registry.claim(COURSE, UBA)).thenReturn(UBA);

    var outcome = run(person("/api/llm/admin/courses/" + COURSE + "/ai-budget", UBA));

    assertThat(outcome.passed).isTrue();
    verify(registry).claim(COURSE, UBA);
  }

  @Test
  void loserOfAClaimRaceIsRejected() throws Exception {
    when(registry.find(COURSE)).thenReturn(Optional.empty());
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
  void serviceWithoutOrganizationOnAnUnknownCourseHasNoOrganization() throws Exception {
    when(registry.find(COURSE)).thenReturn(Optional.empty());
    var request = service("/api/llm/v1/courses/" + COURSE + "/code-evaluations");
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

    assertThat(run(request).passed).isTrue();
    assertThat(scope.organizationId()).isEmpty();
    assertThatThrownBy(scope::requireOrganizationId)
        .isInstanceOf(OrganizationScopeContext.OrganizationScopeUnavailableException.class);
    verify(registry, never()).claim(any(), any());
  }

  @Test
  void routesWithoutACourseAndPublicRoutesAreUntouched() throws Exception {
    assertThat(run(person("/api/llm/me/ai-budget", UBA)).passed).isTrue();
    assertThat(run(person("/api/llm/public/courses/" + COURSE + "/status", UBA)).passed).isTrue();
    verify(registry, never()).find(any());
  }

  @Test
  void modeOffLeavesEveryRouteUntouched() throws Exception {
    scope.setMultiOrgMode("off");

    assertThat(run(person("/api/llm/courses/" + COURSE + "/rubrics", UBA)).passed).isTrue();
    verify(registry, never()).find(any());
  }

  private Outcome run(MockHttpServletRequest request) throws Exception {
    var response = new MockHttpServletResponse();
    var chain = new MockFilterChain();
    filter.doFilter(request, response, chain);
    return new Outcome(response, chain.getRequest() != null);
  }

  private MockHttpServletRequest person(String path, UUID organization) {
    var request = new MockHttpServletRequest("GET", path);
    request.setRequestURI(path);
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

  private record Outcome(MockHttpServletResponse response, boolean passed) { }
}
