package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.p4.authz.AuthzProperties;
import ar.edu.utn.frc.tup.p4.authz.PermissionCache;
import ar.edu.utn.frc.tup.p4.authz.PermissionSnapshot;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort.Membership;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Real HTTP/security/ledger path with authoritative Courses and Users simulated. */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class DelegatedBudgetPermissionIT extends AbstractIntegrationIT {
  @Autowired AuthzProperties properties;
  @Autowired PermissionCache cache;
  @Autowired OrganizationScopeContext scope;
  @MockitoBean CourseMembershipPort memberships;

  private final UUID organization = UUID.randomUUID();
  private final UUID course = UUID.randomUUID();
  private final UUID student = UUID.randomUUID();
  private final AtomicBoolean allowed = new AtomicBoolean(true);

  @BeforeEach
  void fixture() {
    jdbc.update("insert into llm.course_organizations(course_id,organization_id) values (?,?)", course, organization);
    jdbc.update("insert into llm.course_ai_budget(course_cohort_id,version,total_usd,created_by) values (?,1,10,?)",
        course, TEACHER);
    org.mockito.Mockito.doAnswer(call -> new PermissionSnapshot(call.getArgument(0, UUID.class), organization, 1,
        allowed.get() ? Set.of("llm.budget.write") : Set.of())).when(permissions).load(any());
    when(memberships.membership(any(), any(), any())).thenAnswer(call ->
        new Membership(student.equals(call.getArgument(1)) ? "STUDENT" : "PROFESSOR", "ACTIVE", true, true));
    cache.invalidateAll();
    properties.setMode(AuthzProperties.Mode.ON);
  }

  @AfterEach
  void restore() {
    properties.setMode(AuthzProperties.Mode.OFF);
    cache.invalidateAll();
  }

  @Test
  void delegatedWriterIsCheckedBeforeIdempotencyAndCanReplayOnlyWhileAuthorized() throws Exception {
    UUID key = UUID.randomUUID();
    mvc.perform(service(command(key), organization, "llm.golden-set.manage")).andExpect(status().isOk());
    assertThat(allocationCount()).isEqualTo(1);
    allowed.set(false);
    cache.invalidateAll();
    mvc.perform(service(command(key), organization, "llm.golden-set.manage")).andExpect(status().isForbidden());
    assertThat(allocationCount()).isEqualTo(1);
  }

  @Test
  void backOfficeGoldenSetScopeCanWriteWithDelegatedPermission() throws Exception {
    mvc.perform(service(command(UUID.randomUUID()), organization, "llm.golden-set.manage"))
        .andExpect(status().isOk());
    assertThat(allocationCount()).isEqualTo(1);
  }

  @Test
  void humanWithoutPermissionAndServiceWithoutScopeCannotWrite() throws Exception {
    allowed.set(false);
    mvc.perform(GatewayHeaders.humanAs(TEACHER, "PROFESSOR").apply(command(UUID.randomUUID()))
        .header("X-Organization-Id", organization)).andExpect(status().isForbidden());
    // A valid service without the route's scope now gets 403, as the shared authz starter answers.
    mvc.perform(service(command(UUID.randomUUID()), organization, "unrelated.scope"))
        .andExpect(status().isForbidden());
    assertThat(allocationCount()).isZero();
  }

  @Test
  void permissionDoesNotReplaceMembershipOrOrganization() throws Exception {
    when(memberships.membership(any(), any(), any())).thenReturn(new Membership("STUDENT", "ACTIVE", true, false));
    mvc.perform(service(command(UUID.randomUUID()), organization, "llm.golden-set.manage"))
        .andExpect(status().isForbidden());
    UUID otherOrganizationId = UUID.randomUUID();
    var otherOrganization = command(UUID.randomUUID(), otherOrganizationId);
    mvc.perform(service(otherOrganization, otherOrganizationId, "llm.golden-set.manage"))
        .andExpect(status().isNotFound());
    assertThat(allocationCount()).isZero();
  }

  @Test
  void offRetainsTheExistingServiceContract() throws Exception {
    properties.setMode(AuthzProperties.Mode.OFF);
    allowed.set(false);
    mvc.perform(service(command(UUID.randomUUID()), organization, "llm.golden-set.manage"))
        .andExpect(status().isOk());
    assertThat(allocationCount()).isEqualTo(1);
  }

  private MockHttpServletRequestBuilder command(UUID key) {
    return command(key, organization);
  }

  private MockHttpServletRequestBuilder command(UUID key, UUID selectedOrganization) {
    return put("/api/llm/courses/" + course + "/ai-budget/students/" + student + "/credit-allocation")
        .param("organization_id", selectedOrganization.toString()).header("Idempotency-Key", key)
        .header("X-Request-Id", "delegated-budget-regression").contentType(MediaType.APPLICATION_JSON)
        .content("{\"credits\":\"1000\",\"reason\":\"synthetic permission regression\"}");
  }

  private MockHttpServletRequestBuilder service(
      MockHttpServletRequestBuilder request, UUID selectedOrganization, String serviceScope) {
    return GatewayHeaders.serviceAs("backoffice-service", serviceScope).apply(request)
        .header("X-Organization-Id", selectedOrganization)
        .header("X-Delegated-User", TEACHER);
  }

  private int allocationCount() {
    return jdbc.queryForObject("select count(*) from llm.student_ai_allocation where course_cohort_id=?",
        Integer.class, course);
  }
}
