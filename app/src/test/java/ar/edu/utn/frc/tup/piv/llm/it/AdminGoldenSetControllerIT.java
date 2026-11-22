package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Golden set institucional del admin (2026-10-24): CRUD, publicación, versión
 * siguiente, y que el perfil institucional y los cursos lo vean. */
class AdminGoldenSetControllerIT extends AbstractIntegrationIT {
  private static final String GOLDEN_SETS = "/api/llm/admin/golden-sets";
  private static final String TRANSCRIPT =
      "[{\"role\":\"STUDENT\",\"content\":\"¿Cómo calculo la complejidad de una búsqueda binaria?\"}]";
  private static final String CONTEXT =
      "{\"external_challenge_id\":\"c-1\",\"statement\":\"Explicar complejidad logarítmica\"}";
  private static final String FIVE =
      "{\"AUTONOMY\":85,\"CLARITY\":90,\"PROGRESSION\":88,\"COMPLIANCE\":92,\"EFFICIENCY\":85}";

  @Autowired
  private JdbcTemplate jdbc;

  private static String caseBody(String scores) {
    return "{\"transcript\":" + TRANSCRIPT + ",\"challengeContext\":" + CONTEXT
        + ",\"reference_scores\":" + scores + "}";
  }

  private String createDraft(String name) throws Exception {
    return body(mvc.perform(asHumanAdmin(post(GOLDEN_SETS)).content("{\"name\":\"" + name + "\"}"))
        .andExpect(status().isCreated())).get("id").asText();
  }

  private String addCase(String versionId) throws Exception {
    return body(mvc.perform(asHumanAdmin(post(GOLDEN_SETS + "/" + versionId + "/cases"))
        .content(caseBody(FIVE))).andExpect(status().isCreated())).get("id").asText();
  }

  private MockHttpServletRequestBuilder asTeacher(MockHttpServletRequestBuilder request) {
    return asHumanTeacher(request, UUID.randomUUID());
  }

  @Test
  @DisplayName("El admin arma el golden set institucional, lo publica y el perfil lo acepta")
  void theAdminBuildsPublishesAndCalibratesWithTheInstitutionalGoldenSet() throws Exception {
    String version = createDraft("Institucional IT " + UUID.randomUUID());
    String first = addCase(version);
    addCase(version);

    // Con dos casos no se publica (409, como el de curso); con tres, sí.
    mvc.perform(asHumanAdmin(post(GOLDEN_SETS + "/" + version + "/publish")))
        .andExpect(status().isConflict());
    mvc.perform(asHumanAdmin(patch(GOLDEN_SETS + "/" + version + "/cases/" + first))
        .content(caseBody(FIVE.replace("85", "60")))).andExpect(status().isOk());
    addCase(version);
    JsonNode published = body(mvc.perform(asHumanAdmin(post(GOLDEN_SETS + "/" + version + "/publish")))
        .andExpect(status().isOk()));
    // Publicar no expira nada: responde si hay que recalibrar, igual que el golden set de un curso.
    assertThat(published.get("recalibration_required").asBoolean()).isFalse();

    JsonNode detail = body(mvc.perform(asHumanAdmin(get(GOLDEN_SETS + "/" + version)))
        .andExpect(status().isOk()));
    assertThat(detail.get("state").asText()).isEqualTo("PUBLISHED");
    assertThat(detail.get("cases")).hasSize(3);
    assertThat(detail.get("cases").get(0).get("reference_scores").get("AUTONOMY").asInt()).isEqualTo(60);
    assertThat(detail.get("cases").get(0).get("author").asText()).isEqualTo(TEACHER.toString());
    assertThat(jdbc.queryForObject("select f.scope from llm.golden_set_versions v join"
        + " llm.golden_set_families f on f.id = v.family_id where v.id = ?::uuid", String.class, version))
        .isEqualTo("PLATFORM");

    // Publicado, no se toca: ni casos nuevos ni borrarlo.
    mvc.perform(asHumanAdmin(post(GOLDEN_SETS + "/" + version + "/cases")).content(caseBody(FIVE)))
        .andExpect(status().isConflict());
    mvc.perform(asHumanAdmin(delete(GOLDEN_SETS + "/" + version))).andExpect(status().isConflict());

    // El perfil institucional lo acepta junto con la plantilla de rúbrica.
    mvc.perform(asHumanAdmin(post("/api/llm/admin/institutional-calibration/profile"))
            .content("{\"golden_set_version_id\":\"" + version
                + "\",\"rubric_version_id\":\"10000000-0000-0000-0000-000000000002\"}"))
        .andExpect(status().isOk());
    assertThat(body(mvc.perform(asHumanAdmin(get("/api/llm/admin/institutional-calibration/profile")))
        .andExpect(status().isOk())).get("golden_set_version_id").asText()).isEqualTo(version);

    // La versión siguiente copia los casos, y la lista los muestra a los dos.
    JsonNode next = body(mvc.perform(asHumanAdmin(post(GOLDEN_SETS + "/" + version + "/next-version")))
        .andExpect(status().isCreated()));
    assertThat(next.get("version").asInt()).isEqualTo(2);
    assertThat(next.get("based_on_version_id").asText()).isEqualTo(version);
    JsonNode list = body(mvc.perform(asHumanAdmin(get(GOLDEN_SETS))).andExpect(status().isOk()));
    var ids = new java.util.ArrayList<String>();
    list.get("items").forEach(item -> ids.add(item.get("id").asText()));
    assertThat(ids).contains(version, next.get("id").asText());

    // Un curso ve la versión publicada como base para copiar.
    UUID course = UUID.randomUUID();
    JsonNode bases = body(mvc.perform(asHumanTeacher(get("/api/llm/courses/" + course
        + "/golden-sets/base-versions"), course)).andExpect(status().isOk()));
    var baseIds = new java.util.ArrayList<String>();
    bases.get("items").forEach(item -> baseIds.add(item.get("id").asText()));
    assertThat(baseIds).contains(version).doesNotContain(next.get("id").asText());
  }

  @Test
  @DisplayName("Los puntajes son las cinco dimensiones institucionales; un borrador sin uso se borra")
  void casesScoreTheFiveInstitutionalDimensions_andAnUnusedDraftCanBeDeleted() throws Exception {
    String version = createDraft("Borrador IT " + UUID.randomUUID());

    mvc.perform(asHumanAdmin(post(GOLDEN_SETS + "/" + version + "/cases"))
            .content(caseBody("{\"AUTONOMY\":85,\"CLARITY\":90}")))
        .andExpect(status().isBadRequest());
    mvc.perform(asHumanAdmin(post(GOLDEN_SETS + "/" + version + "/cases"))
            .content(caseBody(FIVE.replace("85", "120"))))
        .andExpect(status().isBadRequest());
    mvc.perform(asHumanAdmin(post(GOLDEN_SETS)).content("{\"name\":\"  \"}"))
        .andExpect(status().isUnprocessableEntity());

    String caseId = addCase(version);
    mvc.perform(asHumanAdmin(delete(GOLDEN_SETS + "/" + version + "/cases/" + caseId)))
        .andExpect(status().isNoContent());
    mvc.perform(asHumanAdmin(delete(GOLDEN_SETS + "/" + version + "/cases/" + caseId)))
        .andExpect(status().isConflict());
    mvc.perform(asHumanAdmin(delete(GOLDEN_SETS + "/" + version))).andExpect(status().isNoContent());
    mvc.perform(asHumanAdmin(get(GOLDEN_SETS + "/" + version))).andExpect(status().isNotFound());
    mvc.perform(asHumanAdmin(post(GOLDEN_SETS + "/" + version + "/next-version")))
        .andExpect(status().isConflict());
  }

  @Test
  @DisplayName("Nombre repetido es 409, una versión inexistente es 404 y el orden del caso es el guardado")
  void aRepeatedNameConflicts_aMissingVersionIs404_andTheCaseOrderIsTheStoredOne() throws Exception {
    String name = "Repetido IT " + UUID.randomUUID();
    String version = createDraft(name);
    mvc.perform(asHumanAdmin(post(GOLDEN_SETS)).content("{\"name\":\"" + name.toUpperCase() + "\"}"))
        .andExpect(status().isConflict());
    mvc.perform(asHumanAdmin(post(GOLDEN_SETS)).content("{\"name\":\"" + "x".repeat(161) + "\"}"))
        .andExpect(status().isUnprocessableEntity());

    String missing = GOLDEN_SETS + "/" + UUID.randomUUID();
    mvc.perform(asHumanAdmin(post(missing + "/cases")).content(caseBody(FIVE)))
        .andExpect(status().isNotFound());
    mvc.perform(asHumanAdmin(patch(missing + "/cases/" + UUID.randomUUID())).content(caseBody(FIVE)))
        .andExpect(status().isNotFound());
    mvc.perform(asHumanAdmin(delete(missing + "/cases/" + UUID.randomUUID())))
        .andExpect(status().isNotFound());

    // Casos 0, 1 y 2; se quita el del medio y el nuevo queda en el 3, no en el 2.
    addCase(version);
    String middle = addCase(version);
    addCase(version);
    mvc.perform(asHumanAdmin(delete(GOLDEN_SETS + "/" + version + "/cases/" + middle)))
        .andExpect(status().isNoContent());
    JsonNode added = body(mvc.perform(asHumanAdmin(post(GOLDEN_SETS + "/" + version + "/cases"))
        .content(caseBody(FIVE))).andExpect(status().isCreated()));
    assertThat(jdbc.queryForObject("select case_order from llm.golden_set_cases where id = ?::uuid",
        Integer.class, added.get("id").asText())).isEqualTo(3);
    assertThat(added.get("order").asInt()).isEqualTo(3);
  }

  @Test
  @DisplayName("Solo el admin: un docente recibe 403")
  void aTeacherIsForbidden() throws Exception {
    mvc.perform(asTeacher(get(GOLDEN_SETS))).andExpect(status().isForbidden());
    mvc.perform(asTeacher(post(GOLDEN_SETS)).content("{\"name\":\"x\"}")).andExpect(status().isForbidden());
    mvc.perform(asTeacher(post(GOLDEN_SETS + "/" + UUID.randomUUID() + "/publish")))
        .andExpect(status().isForbidden());
  }
}
