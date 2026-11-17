package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.p4.authz.AuthzProperties;
import ar.edu.utn.frc.tup.p4.authz.PermissionSnapshot;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CreditEconomyAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditEconomyQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditProvenancePort;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** The institutional ADMIN reads the V2 economy of its cohorts without a Courses teaching membership. */
class CreditEconomyAdminReadHttpTest {
  private static final String TRACE = "00-22222222222222222222222222222222-2222222222222222-01";
  private final UUID user = UUID.randomUUID();
  private final UUID tenant = UUID.randomUUID();
  private final UUID course = UUID.randomUUID();
  private final UUID student = UUID.randomUUID();
  private final OrganizationScopeContext organizations = new OrganizationScopeContext();
  private final CourseMembershipPort memberships = mock(CourseMembershipPort.class);
  private final CreditEconomyQueryPort queries = mock(CreditEconomyQueryPort.class);
  private final CreditProvenancePort.Scope scope = new CreditProvenancePort.Scope(tenant, course);
  private Set<String> grants = Set.of("llm.budget.read");
  private MockMvc mvc;

  @BeforeEach
  void setup() {
    var props = new AuthzProperties();
    props.setMode(AuthzProperties.Mode.ON);
    var guard = new CreditEconomyAuthorization(id -> new PermissionSnapshot(id, tenant, 1, grants),
        props, organizations, id -> id.equals(course) ? Optional.of(tenant) : Optional.empty(), memberships);
    when(queries.course(scope)).thenReturn(new CreditEconomyQueryPort.Course(course, "TRACKING", 3, "CREDITS_V1",
        new CreditEconomyQueryPort.CourseFinances("1000.000", "1000.000", "0.000", "800.000", "0.000", "0.000",
            "200.000")));
    when(queries.student(scope, student)).thenReturn(new CreditEconomyQueryPort.Student(course, student, "TRACKING",
        "CREDITS_V1", new CreditEconomyQueryPort.Balance("800.000", "0.000", "0.000", "800.000", "800.000"),
        new CreditEconomyQueryPort.Acquired("0.000", "0.000", "0.000", "0.000", "0.000"),
        new CreditEconomyQueryPort.Restrictions("0.000", "0.000", null, "0.000"),
        new CreditEconomyQueryPort.Reduction("0.000", "800.000"), List.of(), List.of()));
    mvc = MockMvcBuilders.standaloneSetup(new CreditEconomyController(guard, queries))
        .setControllerAdvice(new CreditEconomyAdvice(), new ApiExceptionHandler()).build();
  }

  @AfterEach
  void clear() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void administratorReadsEconomyAndStudentWithoutTeachingMembership() throws Exception {
    authenticate("ADMIN");
    try (var ignored = organizations.bindOrganization(tenant)) {
      mvc.perform(read("/economy", tenant)).andExpect(status().isOk())
          .andExpect(jsonPath("$.mode").value("TRACKING"))
          .andExpect(jsonPath("$.finances.distributable").value("200.000"));
      mvc.perform(read("/students/" + student, tenant)).andExpect(status().isOk())
          .andExpect(jsonPath("$.student_id").value(student.toString()))
          .andExpect(jsonPath("$.mode").value("TRACKING"));
    }
    verifyNoInteractions(memberships);
  }

  @Test
  void activeTeacherStillReadsThroughItsCoursesMembership() throws Exception {
    authenticate("PROFESSOR");
    when(memberships.membership(eq(course), eq(user), any()))
        .thenReturn(new CourseMembershipPort.Membership("PROFESSOR", "ACTIVE", true, true));
    try (var ignored = organizations.bindOrganization(tenant)) {
      mvc.perform(read("/economy", tenant)).andExpect(status().isOk());
    }
    verify(memberships).membership(eq(course), eq(user), any());
  }

  @Test
  void nonTeacherWithoutAdminRoleIsRejectedEvenWithTheReadGrant() throws Exception {
    authenticate("PROFESSOR");
    when(memberships.membership(eq(course), eq(user), any())).thenReturn(null);
    try (var ignored = organizations.bindOrganization(tenant)) {
      mvc.perform(read("/economy", tenant)).andExpect(status().isForbidden());
      mvc.perform(read("/students/" + student, tenant)).andExpect(status().isForbidden());
    }
    verify(queries, never()).course(any());
    verify(queries, never()).student(any(), any());
  }

  @Test
  void administratorStillNeedsTheEffectiveGrantAndItsOwnOrganization() throws Exception {
    authenticate("ADMIN");
    grants = Set.of("llm.my-budget.read");
    try (var ignored = organizations.bindOrganization(tenant)) {
      mvc.perform(read("/economy", tenant)).andExpect(status().isForbidden());
    }
    grants = Set.of("llm.budget.read");
    UUID foreign = UUID.randomUUID();
    try (var ignored = organizations.bindOrganization(foreign)) {
      mvc.perform(read("/economy", foreign)).andExpect(status().isNotFound());
    }
    verify(queries, never()).course(any());
    verifyNoInteractions(memberships);
  }

  private void authenticate(String role) {
    var auth = UsernamePasswordAuthenticationToken.authenticated(user.toString(), null, List.of());
    auth.setDetails(new GatewayCallerDetails(user.toString(), "request-read", TRACE, Set.of(role)));
    SecurityContextHolder.getContext().setAuthentication(auth);
  }

  private MockHttpServletRequestBuilder read(String path, UUID organization) {
    return get("/api/llm/v2/credits/courses/" + course + path)
        .header("X-Principal-Type", "user").header("X-User-Id", user)
        .header("X-Organization-Id", organization).header("X-Request-Id", "request-read").header("traceparent", TRACE);
  }
}
