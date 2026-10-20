package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.generator.FakeOnlyQuestionModel;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.generator.QuestionDraftProducer;
import ar.edu.utn.frc.tup.piv.llm.application.service.generator.GenerationJobRunner;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Recorrido del productor {@code demo} de punta a punta con PostgreSQL real: material de prueba en
 * memoria (el de {@code labs/html/generador-demo}), modelo {@code fake-generator} por el AI Gateway y el
 * control por cohorte apagado, que es como arranca en el server. No hay RAG ni proveedor real.
 */
@TestPropertySource(
    properties = {
      "llm.generator.jobs.enabled=true",
      "llm.generator.jobs.producer=demo",
      "llm.generator.jobs.poll-delay-ms=3600000",
      "llm.generator.require-membership=false",
      "llm.generator.demo-material.all-cohorts=true"
    })
// Su configuración le da un contexto propio: cerrarlo mantiene el Postgres compartido por debajo de
// max_connections para los ITs que corren después.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class GenerationDemoProducerIT extends AbstractIntegrationIT {

  private static final UUID COHORT = UUID.fromString("00000000-0000-0000-0000-00000000de30");
  private static final String BASE = "/api/llm/v1/courses/" + COHORT + "/generation-requests";
  private static final String MATERIAL = "/api/llm/v1/courses/" + COHORT + "/generation-material";
  private static final String EDIT =
      "{\"statement\":\"¿Enunciado editado con longitud suficiente?\","
          + "\"options\":[\"Uno\",\"Dos\",\"Tres\",\"Cuatro\"],\"correct_option_index\":0}";
  private static final String APPROVE = "{\"review_status\":\"APPROVED\"}";

  @Autowired private GenerationJobRunner runner;
  @Autowired private ApplicationContext context;

  @DynamicPropertySource
  static void demoMaterial(DynamicPropertyRegistry registry) {
    registry.add("llm.generator.demo-material.path", () -> repoMaterial().toString());
  }

  @BeforeEach
  void prepare() {
    jdbc.update("delete from llm.generation_review_events");
    jdbc.update("delete from llm.generation_draft_questions");
    jdbc.update("delete from llm.generation_drafts");
    jdbc.update("delete from llm.generation_requests");
    seedFakeFunctionAssignment("generator", "fake-generator");
  }

  /**
   * Docente que llega como usuario por el Gateway (tal como lo hace Tema 04). Con el control por
   * cohorte apagado solo a una identidad de usuario se la exime de la membresía.
   */
  private static MockHttpServletRequestBuilder asProfessor(MockHttpServletRequestBuilder request) {
    return asUser(request, "PROFESSOR");
  }

  private static MockHttpServletRequestBuilder asUser(
      MockHttpServletRequestBuilder request, String role) {
    return request
        .header("X-Principal-Type", "user")
        .header("X-User-Id", TEACHER.toString())
        .header("X-User-Roles", role)
        .contentType(org.springframework.http.MediaType.APPLICATION_JSON);
  }

  private static String body(JsonNode documents) {
    StringBuilder docs = new StringBuilder();
    for (JsonNode document : documents) {
      docs.append(docs.length() == 0 ? "" : ",")
          .append("{\"document_id\":\"")
          .append(document.get("id").asText())
          .append("\"}");
    }
    return """
        {"kind":"THEORY","total_questions":10,
         "type_percent":{"MULTIPLE_CHOICE":60,"TRUE_FALSE":20,"OPEN_ANSWER":20},
         "difficulty_percent":{"MEDIUM":100},
         "documents":[%s],"focus_topic":"fundamentos","instructions":"Preguntas cortas"}"""
        .formatted(docs);
  }

  private JsonNode documents() throws Exception {
    return json.readTree(
        mvc.perform(asProfessor(get(MATERIAL + "/documents")))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString());
  }

  private String readyRequest() throws Exception {
    JsonNode list = documents().get("items");
    assertThat(list).hasSize(3);
    String id =
        json.readTree(
                mvc.perform(
                        asProfessor(post(BASE))
                            .header("Idempotency-Key", UUID.randomUUID().toString())
                            .header("X-Request-Id", "req-demo-1")
                            .content(body(list)))
                    .andExpect(status().isAccepted())
                    .andReturn()
                    .getResponse()
                    .getContentAsString())
            .get("id")
            .asText();
    assertThat(runner.runNext()).isTrue();
    mvc.perform(asProfessor(get(BASE + "/" + id)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("READY"));
    return id;
  }

  private JsonNode draft(String requestId) throws Exception {
    return json.readTree(
        mvc.perform(asProfessor(get(BASE + "/" + requestId + "/draft")))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString());
  }

  @Test
  void theDemoWiringIsFakeOnly() {
    assertThat(context.getBeansOfType(QuestionDraftProducer.class)).hasSize(1);
    assertThat(context.getBeansOfType(FakeOnlyQuestionModel.class)).hasSize(1);
  }

  @Test
  void fullWalkthroughWithTheFakeModel() throws Exception {
    String requestId = readyRequest();
    String draftBase = BASE + "/" + requestId + "/draft";

    JsonNode first = draft(requestId);
    assertThat(first.get("questions")).hasSize(10);
    for (JsonNode question : first.get("questions")) {
      assertThat(question.get("statement").asText()).isNotBlank();
      assertThat(question.get("generation_failed").asBoolean()).isFalse();
    }

    String editable = null;
    for (JsonNode question : first.get("questions")) {
      var result =
          mvc.perform(
                  asProfessor(patch(draftBase + "/questions/" + question.get("id").asText()))
                      .content(EDIT))
              .andReturn();
      if (result.getResponse().getStatus() == 200) {
        editable = question.get("id").asText();
        break;
      }
    }
    assertThat(editable).as("alguna pregunta de opción múltiple editable").isNotNull();

    String regenerated = first.get("questions").get(0).get("id").asText();
    mvc.perform(asProfessor(post(draftBase + "/questions/" + regenerated + "/regeneration")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.regenerations_used").value(1));

    for (JsonNode question : draft(requestId).get("questions")) {
      if ("PENDING".equals(question.get("review_status").asText())) {
        mvc.perform(
                asProfessor(put(draftBase + "/questions/" + question.get("id").asText() + "/review"))
                    .content(APPROVE))
            .andExpect(status().isOk());
      }
    }
    mvc.perform(asProfessor(post(draftBase + "/approval")).content("{}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("APPROVED"))
        .andExpect(jsonPath("$.counts.approved").value(10));
  }

  @Test
  void aRequestWithoutDocumentsAnswers400() throws Exception {
    mvc.perform(
            asProfessor(post(BASE))
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .content(body(json.createArrayNode())))
        .andExpect(status().isBadRequest());
  }

  @Test
  void aRequestWithoutIdentityAnswers401() throws Exception {
    mvc.perform(
            post(BASE)
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType("application/json")
                .content("{}"))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void aStudentAnswers403() throws Exception {
    mvc.perform(
            asUser(post(BASE), "STUDENT")
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .content("{}"))
        .andExpect(status().isForbidden());
    mvc.perform(asUser(get(MATERIAL + "/documents"), "STUDENT")).andExpect(status().isForbidden());
  }

  private static Path repoMaterial() {
    Path directory = Path.of("").toAbsolutePath();
    while (directory != null) {
      Path candidate = directory.resolve("labs").resolve("html").resolve("generador-demo").resolve("material.json");
      if (Files.isRegularFile(candidate)) {
        return candidate;
      }
      directory = directory.getParent();
    }
    throw new IllegalStateException("No se encontró labs/html/generador-demo/material.json");
  }
}
