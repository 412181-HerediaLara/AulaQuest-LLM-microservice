package ar.edu.utn.frc.tup.piv.llm.it;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.p4.authz.AuthzProperties;
import ar.edu.utn.frc.tup.p4.authz.PermissionCache;
import ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Exercises the tutor materials route through the gateway authorization starter. */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class TutorMaterialsRouteIT extends AbstractIntegrationIT {
  private static final String SCOPE = "llm.tutor.interact";
  @Autowired private AuthzProperties properties;
  @Autowired private PermissionCache cache;
  private final UUID organization = UUID.randomUUID();
  private final UUID course = UUID.randomUUID();
  private final UUID learner = UUID.randomUUID();
  private final UUID document = UUID.randomUUID();

  @BeforeEach
  void fixture() {
    jdbc.update("insert into llm.course_organizations(course_id, organization_id) values (?, ?)",
        course, organization);
    jdbc.update("insert into llm.rag_documents (id, course_cohort_id, file_name, file_size_bytes,"
        + " page_count, chunk_count, active) values (?, ?, 'material.pdf', 10, 1, 0, true)",
        document, course);
    cache.invalidateAll();
    properties.setMode(AuthzProperties.Mode.ON);
  }

  @AfterEach
  void restore() {
    properties.setMode(AuthzProperties.Mode.OFF);
    cache.invalidateAll();
  }

  @Test
  void trustedServiceWithScopeCanListMaterials() throws Exception {
    mvc.perform(service(SCOPE).header("X-Organization-Id", organization))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(1))
        .andExpect(jsonPath("$.items[0].id").value(document.toString()))
        .andExpect(jsonPath("$.items[0].name").value("material.pdf"));
  }

  @Test
  void serviceWithoutScopeIsForbidden() throws Exception {
    mvc.perform(service("unrelated.scope").header("X-Organization-Id", organization))
        .andExpect(status().isForbidden());
  }

  @Test
  void otherOrganizationCannotSeeCourse() throws Exception {
    mvc.perform(service(SCOPE).header("X-Organization-Id", UUID.randomUUID()))
        .andExpect(status().isNotFound());
  }

  private MockHttpServletRequestBuilder service(String scope) {
    return GatewayHeaders.serviceAs("practice-service", scope)
        .apply(get("/api/llm/tutor/materials")
            .param("course_cohort_id", course.toString()).param("learner_id", learner.toString()))
        .header("X-Delegated-User", learner.toString());
  }
}
