package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RubricFlowIT extends AbstractIntegrationIT {
  static final String SEEDED_TEMPLATE = "10000000-0000-0000-0000-000000000002";

  @Test
  void courseRubricFromTemplateThroughPublicationAndNextVersion() throws Exception {
    UUID course = UUID.randomUUID();
    String base = "/api/llm/courses/" + course + "/rubrics";

    mvc.perform(asHumanTeacher(get("/api/llm/rubric-templates"), course)).andExpect(status().isOk());
    var created =
        body(
            mvc.perform(
                    asHumanTeacher(post(base), course)
                        .content(
                            "{\"template_version_id\":\""
                                + SEEDED_TEMPLATE
                                + "\",\"name\":\"Rúbrica del curso\"}"))
                .andExpect(status().isCreated()));
    String id = created.path("id").asText();
    assertThat(created.path("state").asText()).isEqualTo("DRAFT");

    mvc.perform(asHumanTeacher(get(base), course)).andExpect(status().isOk());
    var fetched =
        body(mvc.perform(asHumanTeacher(get(base + "/" + id), course)).andExpect(status().isOk()));

    ObjectNode input = json.createObjectNode().put("name", "Rúbrica editada");
    input.set("dimensions", fetched.path("dimensions"));
    long revision = fetched.path("revision").asLong();
    var saved =
        body(
            mvc.perform(
                    asHumanTeacher(patch(base + "/" + id), course)
                        .header("If-Match", revision)
                        .content(input.toString()))
                .andExpect(status().isOk()));
    assertThat(saved.path("revision").asLong()).isGreaterThan(revision);

    // Revisión vieja: conflicto de concurrencia optimista.
    mvc.perform(
            asHumanTeacher(patch(base + "/" + id), course)
                .header("If-Match", revision)
                .content(input.toString()))
        .andExpect(status().isConflict());

    mvc.perform(asHumanTeacher(post(base + "/" + id + "/publish"), course))
        .andExpect(status().isNoContent());
    var next =
        body(
            mvc.perform(asHumanTeacher(post(base + "/" + id + "/next-version"), course))
                .andExpect(status().isCreated()));
    assertThat(next.path("version").asInt()).isEqualTo(2);
  }

  @Test
  void retryingNextVersionWithTheSameIdempotencyKeyReturnsTheSameDraft() throws Exception {
    UUID course = UUID.randomUUID();
    String base = "/api/llm/courses/" + course + "/rubrics";
    String published =
        body(mvc.perform(asHumanTeacher(post(base), course)
                .content("{\"template_version_id\":\"" + SEEDED_TEMPLATE + "\",\"name\":\"Rúbrica\"}"))
            .andExpect(status().isCreated()))
            .path("id").asText();
    mvc.perform(asHumanTeacher(post(base + "/" + published + "/publish"), course))
        .andExpect(status().isNoContent());
    String key = UUID.randomUUID().toString();

    var first = body(mvc.perform(asHumanTeacher(post(base + "/" + published + "/next-version"), course)
            .header("Idempotency-Key", key))
        .andExpect(status().isCreated()));
    var retry = body(mvc.perform(asHumanTeacher(post(base + "/" + published + "/next-version"), course)
            .header("Idempotency-Key", key))
        .andExpect(status().isCreated())
        .andExpect(header().string("Location", base + "/" + first.path("id").asText())));

    assertThat(retry).isEqualTo(first);
    assertThat(first.path("dimensions")).isNotEmpty();
    var list = body(mvc.perform(asHumanTeacher(get(base), course)).andExpect(status().isOk()));
    assertThat(list.path("items")).hasSize(2);
    // La misma clave para partir de otra versión es otro pedido: 422 sin crear nada.
    mvc.perform(asHumanTeacher(post(base + "/" + first.path("id").asText() + "/next-version"), course)
            .header("Idempotency-Key", key))
        .andExpect(status().isUnprocessableEntity());
  }

  @Test
  void retryingNextVersionAfterAnAutosaveReturnsTheCurrentRevision() throws Exception {
    UUID course = UUID.randomUUID();
    String base = "/api/llm/courses/" + course + "/rubrics";
    String published =
        body(mvc.perform(asHumanTeacher(post(base), course)
                .content("{\"template_version_id\":\"" + SEEDED_TEMPLATE + "\",\"name\":\"Rúbrica\"}"))
            .andExpect(status().isCreated()))
            .path("id").asText();
    mvc.perform(asHumanTeacher(post(base + "/" + published + "/publish"), course))
        .andExpect(status().isNoContent());
    String key = UUID.randomUUID().toString();
    String nextVersion = base + "/" + published + "/next-version";
    var first = body(mvc.perform(asHumanTeacher(post(nextVersion), course)
            .header("Idempotency-Key", key))
        .andExpect(status().isCreated()));
    ObjectNode input = json.createObjectNode().put("name", "Rúbrica editada");
    input.set("dimensions", first.path("dimensions"));
    var saved = body(mvc.perform(asHumanTeacher(patch(base + "/" + first.path("id").asText()), course)
            .header("If-Match", first.path("revision").asLong())
            .content(input.toString()))
        .andExpect(status().isOk()));

    var retry = body(mvc.perform(asHumanTeacher(post(nextVersion), course)
            .header("Idempotency-Key", key))
        .andExpect(status().isCreated()));

    assertThat(retry.path("id")).isEqualTo(first.path("id"));
    assertThat(retry.path("revision").asLong()).isEqualTo(saved.path("revision").asLong())
        .isGreaterThan(first.path("revision").asLong());
    assertThat(retry.path("name").asText()).isEqualTo("Rúbrica editada");
  }

  @Test
  void adminTemplateLifecycle() throws Exception {
    UUID course = UUID.randomUUID();
    var seeded =
        body(
            mvc.perform(
                    asHumanAdmin(get("/api/llm/admin/rubric-templates/" + SEEDED_TEMPLATE)))
                .andExpect(status().isOk()));
    ObjectNode input = json.createObjectNode().put("name", "Plantilla nueva");
    input.set("dimensions", seeded.path("dimensions"));

    var created =
        body(
            mvc.perform(
                    asHumanAdmin(post("/api/llm/admin/rubric-templates"))
                        .content(input.toString()))
                .andExpect(status().isCreated()));
    String id = created.path("id").asText();
    mvc.perform(
            asHumanAdmin(patch("/api/llm/admin/rubric-templates/" + id))
                .header("If-Match", created.path("revision").asLong())
                .content(input.toString()))
        .andExpect(status().isOk());
    mvc.perform(asHumanAdmin(post("/api/llm/admin/rubric-templates/" + id + "/publish")))
        .andExpect(status().isOk());
    mvc.perform(asHumanAdmin(post("/api/llm/admin/rubric-templates/" + id + "/next-version")))
        .andExpect(status().isCreated());
  }

  @Test
  void invalidRubricInputIsRejected() throws Exception {
    UUID course = UUID.randomUUID();
    mvc.perform(
            asHumanTeacher(post("/api/llm/courses/" + course + "/rubrics"), course)
                .content("{\"name\":\"\"}"))
        .andExpect(status().isBadRequest());
    mvc.perform(
            asHumanTeacher(post("/api/llm/admin/rubric-templates"), course)
                .content("{\"name\":\"solo\",\"dimensions\":[]}"))
        .andExpect(status().is4xxClientError());
  }
}
