package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagIngestionJobRepository;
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
 * HU #3978, tarea #3987 por HTTP con Postgres real: el docente ve todas las versiones de un
 * material con su estado, hash abreviado y fechas, marcando la activa.
 */
@DisplayName("#3987 — Listado de versiones de un material")
class RagMaterialVersionsEndpointIT extends AbstractIntegrationIT {

  private static final String CONTENT_ID = "cnt-3987";
  private static final String HASH =
      "3f4c2a9b8e7d6c5b4a3f2e1d0c9b8a7f6e5d4c3b2a1f0e9d8c7b6a5f4e3d2c1b";

  @Autowired RagDocumentRepository documents;
  @Autowired RagIngestionJobRepository jobs;

  private final UUID cohort = UUID.randomUUID();

  private UUID indexed(int number) {
    ownCourse(cohort);
    RagDocument document =
        new RagDocument(
            new RagDocument.Identity(UUID.randomUUID(), cohort, OffsetDateTime.now()),
            new RagDocument.Metadata(CONTENT_ID + ".pdf", 100, 1, 2, "preview"),
            new RagDocument.Lifecycle(false));
    documents.saveMaterial(document, source(number), number == 2 ? HASH : "hash-3987-" + number);
    return document.id();
  }

  private static RagIngestionJob.Source source(int number) {
    return new RagIngestionJob.Source(CONTENT_ID, SourceType.LINK, "https://x", null, number, null);
  }

  private MockHttpServletResponse asTeacherOf(UUID teacherCohort, MockHttpServletRequestBuilder request)
      throws Exception {
    return mvc.perform(TutorRagIT.cohortTeacher(TutorRagIT.practice(request), teacherCohort))
        .andReturn()
        .getResponse();
  }

  private MockHttpServletResponse list(String contentId, UUID teacherCohort) throws Exception {
    return asTeacherOf(
        teacherCohort,
        get("/api/llm/rag/materials/" + contentId + "/versions")
            .param("course_cohort_id", cohort.toString()));
  }

  @Test
  @DisplayName("Lista todas las versiones con estado, hash de 12 caracteres y fechas, la activa marcada")
  void listsEveryVersionWithItsStateHashAndDates() throws Exception {
    UUID v1 = indexed(1);
    UUID v2 = indexed(2);
    indexed(3);
    RagIngestionJob queued = jobs.enqueue(cohort, source(4)).orElseThrow();
    assertThat(asTeacherOf(cohort, post("/api/llm/rag/documents/" + v1 + "/activate")).getStatus())
        .isEqualTo(200);
    assertThat(asTeacherOf(cohort, post("/api/llm/rag/documents/" + v2 + "/activate")).getStatus())
        .isEqualTo(200);
    assertThat(asTeacherOf(cohort, delete("/api/llm/rag/documents/" + v1)).getStatus())
        .isEqualTo(204);

    MockHttpServletResponse response = list(CONTENT_ID, cohort);

    assertThat(response.getStatus()).isEqualTo(200);
    JsonNode versions = json.readTree(response.getContentAsString());
    assertThat(versions).hasSize(4);
    assertThat(versions.findValuesAsText("version")).containsExactly("4", "3", "2", "1");
    assertThat(versions.findValuesAsText("state"))
        .containsExactly("queued", "ready", "active", "retired");
    JsonNode pending = versions.get(0);
    // default-property-inclusion: non_null — lo vacío no viaja en el JSON.
    assertThat(pending.has("document_id")).isFalse();
    assertThat(pending.has("content_hash_short")).isFalse();
    assertThat(pending.path("created_at").asText()).isNotBlank();
    JsonNode active = versions.get(2);
    assertThat(active.path("active").asBoolean()).isTrue();
    assertThat(active.path("document_id").asText()).isEqualTo(v2.toString());
    assertThat(active.path("content_hash_short").asText()).isEqualTo(HASH.substring(0, 12));
    assertThat(active.path("activated_at").asText()).isNotBlank();
    JsonNode retired = versions.get(3);
    assertThat(retired.path("active").asBoolean()).isFalse();
    assertThat(retired.path("activated_at").asText()).isNotBlank();
    assertThat(retired.path("retired_at").asText()).isNotBlank();
    assertThat(versions.get(1).has("activated_at")).isFalse();
    assertThat(versions.get(1).has("retired_at")).isFalse();
    assertThat(queued.id()).isNotNull();
  }

  @Test
  @DisplayName("Un docente de otra cohorte recibe 403 ProblemDetail")
  void aTeacherOfAnotherCohortGets403() throws Exception {
    indexed(1);

    MockHttpServletResponse response = list(CONTENT_ID, UUID.randomUUID());

    assertThat(response.getStatus()).isEqualTo(403);
    assertThat(response.getContentType()).startsWith("application/problem+json");
  }

  @Test
  @DisplayName("Sin cohorte, con una cohorte inválida o un content_id demasiado largo: 400")
  void invalidRequestsAre400() throws Exception {
    assertThat(
            asTeacherOf(cohort, get("/api/llm/rag/materials/" + CONTENT_ID + "/versions"))
                .getStatus())
        .isEqualTo(400);
    assertThat(
            asTeacherOf(
                    cohort,
                    get("/api/llm/rag/materials/" + CONTENT_ID + "/versions")
                        .param("course_cohort_id", "no-es-uuid"))
                .getStatus())
        .isEqualTo(400);
    MockHttpServletResponse tooLong = list("x".repeat(256), cohort);
    assertThat(tooLong.getStatus()).isEqualTo(400);
    assertThat(tooLong.getContentType()).startsWith("application/problem+json");
  }

  @Test
  @DisplayName("Un material sin versiones en la cohorte devuelve una lista vacía")
  void anUnknownMaterialIsAnEmptyList() throws Exception {
    MockHttpServletResponse response = list("cnt-sin-versiones", cohort);

    assertThat(response.getStatus()).isEqualTo(200);
    assertThat(json.readTree(response.getContentAsString())).isEmpty();
  }
}
