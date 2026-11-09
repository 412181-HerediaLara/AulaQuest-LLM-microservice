package ar.edu.utn.frc.tup.piv.llm.it;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.p4.authz.AuthzProperties;
import ar.edu.utn.frc.tup.p4.authz.PermissionCache;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders;
import java.util.UUID;
import java.util.List;
import java.util.Map;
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
  @MockitoSpyBean private RagDocumentRepository documents;
  // Los modelos se asignan por organización (PR 2): la de test tiene los fake sembrados.
  private final UUID organization = ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID;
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

  @Test
  void invalidCohortReturnsProblemDetail() throws Exception {
    mvc.perform(GatewayHeaders.serviceAs("practice-service", SCOPE)
        .apply(get("/api/llm/tutor/materials").param("course_cohort_id", "invalid"))
        .header("X-Organization-Id", organization))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
  }

  @Test
  void persistenceFailureReturnsSafeProblemDetail() throws Exception {
    doThrow(new DataAccessResourceFailureException("sensitive database connection detail"))
        .when(documents).findActiveByCourse(course);
    mvc.perform(service(SCOPE).header("X-Organization-Id", organization))
        .andExpect(status().isInternalServerError())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.status").value(500))
        .andExpect(content().string(org.hamcrest.Matchers.not(
            org.hamcrest.Matchers.containsString("sensitive database connection detail"))));
  }

  @Test
  void rejectedSelectionCanBeRetriedWithTheSameKey() throws Exception {
    UUID key = UUID.randomUUID();
    UUID attempt = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    mvc.perform(interaction(key, attempt, challenge, UUID.randomUUID()))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    mvc.perform(interaction(key, attempt, challenge, document))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.conversacion_id").isNotEmpty());
  }

  private MockHttpServletRequestBuilder interaction(UUID key, UUID attempt, UUID challenge, UUID selected)
      throws Exception {
    return GatewayHeaders.serviceAs("practice-service", SCOPE)
        .apply(post("/api/llm/tutor/interactions"))
        .header("X-Organization-Id", organization)
        .header("X-Delegated-User", learner.toString())
        .header("Idempotency-Key", key.toString())
        .contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(Map.of("attempt_id", attempt, "challenge_id", challenge,
            "course_cohort_id", course, "learner_id", learner, "message", "¿Cómo empiezo?",
            "risk_level", "low", "document_ids", List.of(selected))));
  }

  private MockHttpServletRequestBuilder service(String scope) {
    return GatewayHeaders.serviceAs("practice-service", scope)
        .apply(get("/api/llm/tutor/materials")
            .param("course_cohort_id", course.toString()).param("learner_id", learner.toString()))
        .header("X-Delegated-User", learner.toString());
  }
}
