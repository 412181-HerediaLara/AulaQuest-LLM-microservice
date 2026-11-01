package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * HU #3978, tarea #3984 por HTTP con Postgres real: el docente del curso activa y retira versiones;
 * una transición que la máquina de estados no autoriza responde 409 ProblemDetail y un docente de
 * otra cohorte recibe 404, sin distinguir si el material existe.
 */
@DisplayName("#3984 — Endpoints de activación y retiro de versiones")
class RagVersionEndpointsIT extends AbstractIntegrationIT {

  private static final String CONTENT_ID = "cnt-3984";

  @Autowired RagDocumentRepository documents;

  private final UUID cohort = UUID.randomUUID();

  private UUID version(int number, boolean active) {
    ownCourse(cohort);
    RagDocument document =
        new RagDocument(
            new RagDocument.Identity(UUID.randomUUID(), cohort, OffsetDateTime.now()),
            new RagDocument.Metadata(CONTENT_ID + ".pdf", 100, 1, 2, "preview"),
            new RagDocument.Lifecycle(active));
    documents.saveMaterial(
        document,
        new RagIngestionJob.Source(CONTENT_ID, SourceType.LINK, "https://x", null, number, null),
        "hash-3984-" + number);
    return document.id();
  }

  private MockHttpServletResponse call(MockHttpServletRequestBuilder request, UUID asTeacherOf)
      throws Exception {
    return mvc.perform(TutorRagIT.cohortTeacher(TutorRagIT.practice(request), asTeacherOf))
        .andReturn()
        .getResponse();
  }

  private MockHttpServletResponse activate(UUID id, UUID asTeacherOf) throws Exception {
    return call(post("/api/llm/rag/documents/" + id + "/activate"), asTeacherOf);
  }

  private MockHttpServletResponse retire(UUID id, UUID asTeacherOf) throws Exception {
    return call(delete("/api/llm/rag/documents/" + id), asTeacherOf);
  }

  @Test
  @DisplayName("El docente del curso activa una versión lista: 200 y queda como la activa")
  void theCourseTeacherActivatesAReadyVersion() throws Exception {
    UUID v1 = version(1, true);
    UUID v2 = version(2, false);

    MockHttpServletResponse response = activate(v2, cohort);

    assertThat(response.getStatus()).isEqualTo(200);
    assertThat(json.readTree(response.getContentAsString()).path("active").asBoolean()).isTrue();
    assertThat(documents.findById(v1).orElseThrow().active()).isFalse();
  }

  @Test
  @DisplayName("Activar una versión retirada es 409 ProblemDetail con los estados de la transición")
  void activatingARetiredVersionIsAConflict() throws Exception {
    UUID v1 = version(1, true);
    assertThat(retire(v1, cohort).getStatus()).isEqualTo(204);

    MockHttpServletResponse response = activate(v1, cohort);

    assertThat(response.getStatus()).isEqualTo(409);
    assertThat(response.getContentType()).startsWith("application/problem+json");
    JsonNode problem = json.readTree(response.getContentAsString());
    assertThat(problem.path("error").asText()).isEqualTo("document_cannot_be_activated");
    assertThat(problem.path("from_state").asText()).isEqualTo("retired");
    assertThat(problem.path("to_state").asText()).isEqualTo("active");
    assertThat(problem.path("detail").asText()).contains("RETIRED -> ACTIVE");
  }

  @Test
  @DisplayName("Un docente de otra cohorte recibe 404 al activar o retirar y nada cambia")
  void aTeacherOfAnotherCohortGets404() throws Exception {
    UUID v1 = version(1, true);
    UUID v2 = version(2, false);
    UUID otherCohort = UUID.randomUUID();

    assertThat(activate(v2, otherCohort).getStatus()).isEqualTo(404);
    assertThat(retire(v1, otherCohort).getStatus()).isEqualTo(404);
    assertThat(documents.findById(v1).orElseThrow().active()).isTrue();
    assertThat(documents.findById(v2).orElseThrow().active()).isFalse();
    assertThat(documents.isRetired(v1)).isFalse();
  }

  @Test
  @DisplayName("Una versión inexistente responde 404 ProblemDetail")
  void anUnknownVersionIs404() throws Exception {
    MockHttpServletResponse response = activate(UUID.randomUUID(), cohort);

    assertThat(response.getStatus()).isEqualTo(404);
    assertThat(response.getContentType()).startsWith("application/problem+json");
  }
}
