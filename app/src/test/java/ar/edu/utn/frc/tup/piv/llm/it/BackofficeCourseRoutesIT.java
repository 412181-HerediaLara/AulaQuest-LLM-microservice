package ar.edu.utn.frc.tup.piv.llm.it;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** El starter corta a un servicio antes del handler si la ruta no lista su scope: Back Office
 * sigue llegando a las claves y a los modelos del curso, que su autorización ya acepta. */
class BackofficeCourseRoutesIT extends AbstractIntegrationIT {
  private final UUID course = UUID.randomUUID();

  @Test
  void backofficeReadsTheCourseKeysAndModelsAsAService() throws Exception {
    ownCourse(course);
    String base = "/api/llm/courses/" + course;

    mvc.perform(asTeacher(get(base + "/providers"), course)).andExpect(status().isOk());
    mvc.perform(asTeacher(get(base + "/secret-store/status"), course)).andExpect(status().isOk());
    mvc.perform(asTeacher(get(base + "/provider-credentials"), course)).andExpect(status().isOk());
    mvc.perform(asTeacher(get(base + "/model-assignments"), course)).andExpect(status().isOk());
    mvc.perform(asTeacher(get("/api/llm/admin/course-model-overrides"), course))
        .andExpect(status().isOk());
  }

  @Test
  void aServiceWithoutTheScopeIsStoppedBeforeTheHandler() throws Exception {
    ownCourse(course);

    mvc.perform(get("/api/llm/courses/" + course + "/provider-credentials")
            .header("X-Principal-Type", "service")
            .header("X-Service-Id", "backoffice-service")
            .header("X-Organization-Id", TestOrganization.ID.toString())
            .header("X-Service-Scopes", "llm.tutor.interact")
            .header("X-Delegated-User", UUID.randomUUID().toString()))
        .andExpect(status().isForbidden());
  }
}
