package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class GoldenSetFlowIT extends AbstractIntegrationIT {

  static final String CASE =
      """
{"transcript":[{"role":"STUDENT","content":"¿Cómo calculo la complejidad de una búsqueda binaria?"}],
 "challengeContext":{"statement":"Explicar complejidad logarítmica","expectedKeyPoints":["mitad","O(log n)"]},
 "author":"Docente","reference_scores":{"AUTONOMY":85,"CLARITY":90,"PROGRESSION":88,"COMPLIANCE":92,"EFFICIENCY":85},
 "score_justifications":{"AUTONOMY":"resolvió solo"}}""";

  private String draftWithCases(UUID course, int cases) throws Exception {
    String base = "/api/llm/courses/" + course + "/golden-sets";
    String id =
        body(mvc.perform(asHumanTeacher(post(base), course).content("{\"name\":\"Banco\"}"))
                .andExpect(status().isCreated()))
            .path("id")
            .asText();
    for (int i = 0; i < cases; i++) {
      mvc.perform(asHumanTeacher(post(base + "/" + id + "/cases"), course).content(CASE))
          .andExpect(status().isCreated());
    }
    return id;
  }

  @Test
  void draftLifecycleFromCreationToNextVersion() throws Exception {
    UUID course = UUID.randomUUID();
    String base = "/api/llm/courses/" + course + "/golden-sets";
    String id = draftWithCases(course, 1);

    var detail =
        body(mvc.perform(asHumanTeacher(get(base + "/" + id), course)).andExpect(status().isOk()));
    assertThat(detail.path("cases")).hasSize(1);
    String caseId = detail.path("cases").get(0).path("id").asText();

    // Con un solo caso no se puede publicar (exige entre 3 y 12).
    mvc.perform(asHumanTeacher(post(base + "/" + id + "/publish"), course))
        .andExpect(status().isConflict());

    mvc.perform(asHumanTeacher(patch(base + "/" + id + "/cases/" + caseId), course).content(CASE))
        .andExpect(status().isOk());
    for (int i = 0; i < 2; i++) {
      mvc.perform(asHumanTeacher(post(base + "/" + id + "/cases"), course).content(CASE))
          .andExpect(status().isCreated());
    }
    mvc.perform(asHumanTeacher(post(base + "/" + id + "/publish"), course)).andExpect(status().isOk());

    var list = body(mvc.perform(asHumanTeacher(get(base), course)).andExpect(status().isOk()));
    assertThat(list.path("items")).hasSize(1);

    // Una versión publicada es inmutable: agregar casos falla y la única vía es una versión nueva.
    mvc.perform(asHumanTeacher(post(base + "/" + id + "/cases"), course).content(CASE))
        .andExpect(status().is4xxClientError());
    var next =
        body(
            mvc.perform(asHumanTeacher(post(base + "/" + id + "/next-version"), course))
                .andExpect(status().isCreated()));
    assertThat(next.path("version").asInt()).isEqualTo(2);
    mvc.perform(asHumanTeacher(delete(base + "/" + next.path("id").asText()), course))
        .andExpect(status().isNoContent());
  }

  @Test
  void retryingNextVersionWithTheSameIdempotencyKeyReturnsTheSameDraft() throws Exception {
    UUID course = UUID.randomUUID();
    String base = "/api/llm/courses/" + course + "/golden-sets";
    String published = draftWithCases(course, 3);
    mvc.perform(asHumanTeacher(post(base + "/" + published + "/publish"), course))
        .andExpect(status().isOk());
    String key = UUID.randomUUID().toString();

    var first = body(mvc.perform(asHumanTeacher(post(base + "/" + published + "/next-version"), course)
            .header("Idempotency-Key", key))
        .andExpect(status().isCreated()));
    var retry = body(mvc.perform(asHumanTeacher(post(base + "/" + published + "/next-version"), course)
            .header("Idempotency-Key", key))
        .andExpect(status().isCreated())
        .andExpect(header().string("Location", base + "/" + first.path("id").asText())));

    assertThat(retry).isEqualTo(first);
    var list = body(mvc.perform(asHumanTeacher(get(base), course)).andExpect(status().isOk()));
    assertThat(list.path("items")).hasSize(2);
    // La misma clave para partir de otra versión es otro pedido: 422 sin crear nada.
    mvc.perform(asHumanTeacher(post(base + "/" + first.path("id").asText() + "/next-version"), course)
            .header("Idempotency-Key", key))
        .andExpect(status().isUnprocessableEntity());
  }

  @Test
  void retryingAfterTheDraftWasPublishedReturnsItAsItIsNow() throws Exception {
    UUID course = UUID.randomUUID();
    String base = "/api/llm/courses/" + course + "/golden-sets";
    String published = draftWithCases(course, 3);
    mvc.perform(asHumanTeacher(post(base + "/" + published + "/publish"), course))
        .andExpect(status().isOk());
    String key = UUID.randomUUID().toString();
    String nextVersion = base + "/" + published + "/next-version";
    String draft = body(mvc.perform(asHumanTeacher(post(nextVersion), course)
            .header("Idempotency-Key", key))
        .andExpect(status().isCreated())).path("id").asText();
    mvc.perform(asHumanTeacher(post(base + "/" + draft + "/publish"), course))
        .andExpect(status().isOk());

    var retry = body(mvc.perform(asHumanTeacher(post(nextVersion), course)
            .header("Idempotency-Key", key))
        .andExpect(status().isCreated()));

    assertThat(retry.path("id").asText()).isEqualTo(draft);
    assertThat(retry.path("state").asText()).isEqualTo("PUBLISHED");
  }

  @Test
  void retryingAfterTheDraftWasDeletedCreatesANewDraftForTheSameKey() throws Exception {
    UUID course = UUID.randomUUID();
    String base = "/api/llm/courses/" + course + "/golden-sets";
    String published = draftWithCases(course, 3);
    mvc.perform(asHumanTeacher(post(base + "/" + published + "/publish"), course))
        .andExpect(status().isOk());
    String key = UUID.randomUUID().toString();
    String nextVersion = base + "/" + published + "/next-version";
    String deleted = body(mvc.perform(asHumanTeacher(post(nextVersion), course)
            .header("Idempotency-Key", key))
        .andExpect(status().isCreated())).path("id").asText();
    mvc.perform(asHumanTeacher(delete(base + "/" + deleted), course))
        .andExpect(status().isNoContent());

    var recreated = body(mvc.perform(asHumanTeacher(post(nextVersion), course)
            .header("Idempotency-Key", key))
        .andExpect(status().isCreated()));
    String id = recreated.path("id").asText();
    assertThat(id).isNotEqualTo(deleted);
    mvc.perform(asHumanTeacher(get(base + "/" + id), course)).andExpect(status().isOk());

    // A partir de ahí la clave responde por el borrador nuevo, sin crear un tercero.
    var retry = body(mvc.perform(asHumanTeacher(post(nextVersion), course)
            .header("Idempotency-Key", key))
        .andExpect(status().isCreated()));
    assertThat(retry).isEqualTo(recreated);
    var list = body(mvc.perform(asHumanTeacher(get(base), course)).andExpect(status().isOk()));
    assertThat(list.path("items")).hasSize(2);
  }

  @Test
  void batchDetailsReturnsPublishedVersionsWithCasesAndRejectsInvalidVersions() throws Exception {
    UUID course = UUID.randomUUID();
    String base = "/api/llm/courses/" + course + "/golden-sets";
    String version = draftWithCases(course, 3);
    mvc.perform(asHumanTeacher(post(base + "/" + version + "/publish"), course))
        .andExpect(status().isOk());

    var response = body(mvc.perform(asHumanTeacher(post(base + "/details:batch"), course)
            .contentType("application/json")
            .content("{\"versionIds\":[\"" + version + "\"]}"))
        .andExpect(status().isOk()));
    assertThat(response.path("items")).hasSize(1);
    assertThat(response.path("items").get(0).path("cases")).hasSize(3);

    mvc.perform(asHumanTeacher(post(base + "/details:batch"), course)
            .contentType("application/json")
            .content("{\"versionIds\":[\"" + UUID.randomUUID() + "\"]}"))
        .andExpect(status().isNotFound());
    String nextDraft = body(mvc.perform(asHumanTeacher(post(base + "/" + version + "/next-version"), course)
            .contentType("application/json"))
        .andExpect(status().isCreated())).path("id").asText();
    mvc.perform(asHumanTeacher(post(base + "/details:batch"), course)
            .contentType("application/json")
            .content("{\"versionIds\":[\"" + nextDraft + "\"]}"))
        .andExpect(status().isUnprocessableEntity());
    mvc.perform(asHumanTeacher(post(base + "/details:batch"), course)
            .contentType("application/json")
            .content("{\"versionIds\":[]}"))
        .andExpect(status().isBadRequest());
    mvc.perform(asHumanTeacher(post(base + "/details:batch"), UUID.randomUUID())
            .content("{\"versionIds\":[\"" + version + "\"]}"))
        .andExpect(status().isForbidden());
  }

  @Test
  void copyFromBaseRequiresAnInstitutionalPublishedBase() throws Exception {
    UUID source = UUID.randomUUID();
    String published = draftWithCases(source, 3);
    mvc.perform(
            asHumanTeacher(
                post("/api/llm/courses/" + source + "/golden-sets/" + published + "/publish"),
                source))
        .andExpect(status().isOk());

    UUID target = UUID.randomUUID();
    mvc.perform(
            asHumanTeacher(
                post("/api/llm/courses/" + target + "/golden-sets/copy-from-base/" + published),
                target))
        .andExpect(status().isConflict());
  }

  @Test
  void aTeacherListsThePublishedBaseVersionsAndCopiesOne() throws Exception {
    UUID family = UUID.randomUUID();
    UUID published = UUID.randomUUID();
    UUID draft = UUID.randomUUID();
    String name = "Base IT " + family;
    jdbc.update(
        "insert into llm.golden_set_families (id, scope, name, next_version, created_by_user_id, organization_id)"
            + " values (?, 'PLATFORM', ?, 3, ?, 'a0000000-0000-4000-8000-000000000001')",
        family, name, TEACHER);
    jdbc.update(
        "insert into llm.golden_set_versions (id, family_id, version_no, state, created_by_user_id,"
            + " published_at) values (?, ?, 1, 'PUBLISHED', ?, now())",
        published, family, TEACHER);
    jdbc.update(
        "insert into llm.golden_set_versions (id, family_id, version_no, state, created_by_user_id)"
            + " values (?, ?, 2, 'DRAFT', ?)",
        draft, family, TEACHER);
    UUID course = UUID.randomUUID();
    String base = "/api/llm/courses/" + course + "/golden-sets";

    var items = body(mvc.perform(asHumanTeacher(get(base + "/base-versions"), course))
        .andExpect(status().isOk())).path("items");

    var ours = new java.util.ArrayList<com.fasterxml.jackson.databind.JsonNode>();
    items.forEach(item -> {
      if (name.equals(item.path("name").asText())) {
        ours.add(item);
      }
    });
    assertThat(ours).hasSize(1);
    assertThat(ours.getFirst().path("id").asText()).isEqualTo(published.toString());
    assertThat(ours.getFirst().path("family_id").asText()).isEqualTo(family.toString());
    assertThat(ours.getFirst().path("version").asInt()).isEqualTo(1);
    assertThat(ours.getFirst().path("case_count").asInt()).isZero();
    mvc.perform(asHumanTeacher(post(base + "/copy-from-base/" + published), course))
        .andExpect(status().isCreated());
    mvc.perform(asHumanTeacher(get(base + "/base-versions"), UUID.randomUUID()))
        .andExpect(status().isForbidden());
  }

  @Test
  void aCaseIsRemovedOnlyFromADraftAndTheDetailCarriesWhatThePatchNeeds() throws Exception {
    UUID course = UUID.randomUUID();
    String base = "/api/llm/courses/" + course + "/golden-sets";
    String id = draftWithCases(course, 4);
    var detail =
        body(mvc.perform(asHumanTeacher(get(base + "/" + id), course)).andExpect(status().isOk()));
    var first = detail.path("cases").get(0);
    assertThat(first.path("challengeContext").path("statement").asText())
        .isEqualTo("Explicar complejidad logarítmica");
    assertThat(first.path("score_justifications").path("AUTONOMY").asText())
        .isEqualTo("resolvió solo");
    assertThat(first.path("author").asText()).isEqualTo(TEACHER.toString());
    assertThat(first.has("review_state")).isTrue();

    mvc.perform(asHumanTeacher(delete(base + "/" + id + "/cases/" + first.path("id").asText()),
            course))
        .andExpect(status().isNoContent());
    var after =
        body(mvc.perform(asHumanTeacher(get(base + "/" + id), course)).andExpect(status().isOk()));
    assertThat(after.path("cases")).hasSize(3);
    mvc.perform(asHumanTeacher(delete(base + "/" + id + "/cases/" + first.path("id").asText()),
            course))
        .andExpect(status().isConflict());

    mvc.perform(asHumanTeacher(post(base + "/" + id + "/publish"), course))
        .andExpect(status().isOk());
    String published = after.path("cases").get(0).path("id").asText();
    mvc.perform(asHumanTeacher(delete(base + "/" + id + "/cases/" + published), course))
        .andExpect(status().isConflict());
  }

  @Test
  void rejectsMissingScopeOtherCourseAndUnknownVersion() throws Exception {
    UUID course = UUID.randomUUID();
    String base = "/api/llm/courses/" + course + "/golden-sets";
    mvc.perform(
            get(base)
                .header("X-Principal-Type", "service")
                .header("X-Service-Id", "backoffice-service")
                .header("X-Service-Scopes", "otro.scope"))
        .andExpect(status().isForbidden());
    mvc.perform(get(base)).andExpect(status().isUnauthorized());
    mvc.perform(asHumanTeacher(get(base), UUID.randomUUID())).andExpect(status().isForbidden());
    mvc.perform(asHumanTeacher(get(base + "/" + UUID.randomUUID()), course))
        .andExpect(status().isNotFound());
    mvc.perform(
            post(base)
                .header("X-Principal-Type", "user")
                .header("X-User-Id", "no-uuid")
                .header("X-User-Roles", "TEACHER")
                .contentType("application/json")
                .content("{}"))
        .andExpect(status().isForbidden());
    mvc.perform(
            post(base)
                .header("X-Principal-Type", "service")
                .header("X-Service-Id", "backoffice-service")
                .header("X-Service-Scopes", "llm.golden-set.manage")
                .contentType("application/json")
                .content("{}"))
        .andExpect(status().isForbidden());
  }
}
