package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Biblioteca comunitaria de plantillas (G03): publicar, listar, ver y clonar contra PostgreSQL real. */
class EvaluationPresetFlowIT extends AbstractIntegrationIT {
  private static final String BASE = "/api/llm/evaluation-presets";
  private static final String SCORES =
      "{\"AUTONOMY\":80,\"CLARITY\":70,\"PROGRESSION\":60,\"COMPLIANCE\":90,\"EFFICIENCY\":75}";
  private static final String ANCHORS =
      "{\"low\":{\"behavior\":\"copia\",\"referenceScore\":10},"
          + "\"medium\":{\"behavior\":\"adapta\",\"referenceScore\":50},"
          + "\"high\":{\"behavior\":\"razona\",\"referenceScore\":90}}";

  /** Otro docente, distinto del autor ({@code TEACHER}), para probar visibilidad. */
  private static final UUID OTHER_TEACHER = UUID.fromString("22222222-2222-2222-2222-222222222222");

  @Test
  void publishListGetAndCloneAPublicPresetEndToEnd() throws Exception {
    UUID source = UUID.randomUUID();
    ownCourse(source);
    UUID rubric = publishedModularRubric(source);
    UUID goldenSet = publishedGoldenSet(source, 2);
    String title = "Plantilla " + UUID.randomUUID();

    var created =
        mvc.perform(
                asHumanTeacher(post(BASE), source)
                    .header("Idempotency-Key", UUID.randomUUID().toString())
                    .content(publishBody(title, "PUBLIC", rubric, goldenSet)))
            .andExpect(status().isCreated())
            .andExpect(header().string("Location", org.hamcrest.Matchers.startsWith(BASE + "/")));
    JsonNode preset = body(created);
    String presetId = preset.path("id").asText();
    assertThat(preset.path("author_user_id").asText()).isEqualTo(TEACHER.toString());
    assertThat(preset.path("rubric_snapshot").path("kind").asText()).isEqualTo("MODULAR_CUSTOM");
    assertThat(preset.path("rubric_snapshot").path("dimensions")).hasSize(2);
    assertThat(preset.path("golden_set_snapshot").path("cases")).hasSize(2);
    assertThat(preset.path("suggested_user_prompt").asText()).isEqualTo("Guía sin dar la solución");
    // Los snapshots viajan con claves estructurales en snake_case, sin tocar el JSONB interno.
    assertThat(preset.path("rubric_snapshot").path("user_prompt").asText())
        .isEqualTo("Guía sin dar la solución");
    assertThat(preset.path("rubric_snapshot").has("userPrompt")).isFalse();
    JsonNode firstDimension = preset.path("rubric_snapshot").path("dimensions").get(0);
    assertThat(firstDimension.path("display_order").asInt()).isZero();
    assertThat(firstDimension.has("displayOrder")).isFalse();
    assertThat(firstDimension.path("anchors").path("low").path("reference_score").asInt()).isEqualTo(10);
    JsonNode firstCase = preset.path("golden_set_snapshot").path("cases").get(0);
    assertThat(firstCase.path("reference_scores").path("AUTONOMY").asInt()).isEqualTo(80);
    assertThat(firstCase.path("review_state").asText()).isEqualTo("REVIEWED");
    assertThat(firstCase.has("referenceScores")).isFalse();
    assertThat(firstCase.path("challengeContext").path("statement").asText())
        .isEqualTo("Recorrer una lista");
    assertThat(firstCase.path("transcript").get(0).path("role").asText()).isEqualTo("STUDENT");

    UUID target = UUID.randomUUID();
    ownCourse(target);
    JsonNode page =
        body(mvc.perform(asUser(get(BASE).param("q", title), OTHER_TEACHER, target)).andExpect(status().isOk()));
    assertThat(page.path("total").asInt()).isEqualTo(1);
    JsonNode card = page.path("items").get(0);
    assertThat(card.path("id").asText()).isEqualTo(presetId);
    assertThat(card.path("dimension_count").asInt()).isEqualTo(2);
    assertThat(card.path("golden_set_case_count").asInt()).isEqualTo(2);
    assertThat(card.has("rubric_snapshot")).isFalse();

    JsonNode farPage = body(mvc.perform(asUser(get(BASE).param("q", title)
            .param("page", Integer.toString(Integer.MAX_VALUE)).param("size", "100"), OTHER_TEACHER, target))
        .andExpect(status().isOk()));
    assertThat(farPage.path("items")).isEmpty();
    assertThat(farPage.path("total").asInt()).isEqualTo(1);

    mvc.perform(asUser(get(BASE + "/" + presetId), OTHER_TEACHER, target)).andExpect(status().isOk());

    String cloneUrl = BASE + "/" + presetId + "/clone-to-course/" + target;
    String key = UUID.randomUUID().toString();
    JsonNode clone =
        body(mvc.perform(asUser(post(cloneUrl), OTHER_TEACHER, target).header("Idempotency-Key", key))
            .andExpect(status().isCreated()));
    assertThat(clone.path("state").asText()).isEqualTo("DRAFT");
    assertThat(clone.path("rubric_kind").asText()).isEqualTo("MODULAR_CUSTOM");
    assertThat(clone.path("custom_dimensions")).hasSize(2);
    UUID cloned = UUID.fromString(clone.path("id").asText());

    // El borrador vive en el curso destino, con ids propios y las mismas dimensiones.
    var row =
        jdbc.queryForMap(
            "select f.scope, f.course_id, v.state::text as state, v.rubric_kind, v.user_prompt"
                + " from llm.rubric_version_v2 v join llm.rubric_families f on f.id = v.family_id"
                + " where v.id = ?",
            cloned);
    assertThat(row).containsEntry("scope", "COURSE").containsEntry("course_id", target)
        .containsEntry("state", "DRAFT").containsEntry("rubric_kind", "MODULAR_CUSTOM")
        .containsEntry("user_prompt", "Guía sin dar la solución");
    assertThat(jdbc.queryForList(
            "select dimension_key from llm.rubric_custom_dimensions where rubric_version_id = ?"
                + " order by display_order", String.class, cloned))
        .containsExactly("uso_ia", "reflexion");
    assertThat(goldenSetCasesInCourse(target)).isEqualTo(2);
    assertThat(jdbc.queryForObject(
            "select count(*) from llm.golden_set_cases c join llm.golden_set_versions v"
                + " on v.id = c.golden_set_version_id join llm.golden_set_families f on f.id = v.family_id"
                + " where f.course_id = ? and c.author = ?", Integer.class, target, OTHER_TEACHER.toString()))
        .isEqualTo(2);

    // Reintentar con la misma clave devuelve el mismo borrador y no crea otro.
    JsonNode replay =
        body(mvc.perform(asUser(post(cloneUrl), OTHER_TEACHER, target).header("Idempotency-Key", key))
            .andExpect(status().isCreated()));
    assertThat(replay.path("id").asText()).isEqualTo(cloned.toString());
    assertThat(rubricsInCourse(target)).isEqualTo(1);

    // Con otra clave se puede volver a clonar; el nombre del Golden Set no choca.
    mvc.perform(asUser(post(cloneUrl), OTHER_TEACHER, target).header("Idempotency-Key", UUID.randomUUID().toString()))
        .andExpect(status().isCreated());
    assertThat(rubricsInCourse(target)).isEqualTo(2);
    assertThat(goldenSetCasesInCourse(target)).isEqualTo(4);

    // Ni la plantilla ni la rúbrica de origen cambian.
    JsonNode again = body(mvc.perform(asHumanTeacher(get(BASE + "/" + presetId), source)).andExpect(status().isOk()));
    assertThat(again.path("rubric_snapshot")).isEqualTo(preset.path("rubric_snapshot"));
    assertThat(jdbc.queryForObject(
            "select state::text from llm.rubric_version_v2 where id = ?", String.class, rubric))
        .isEqualTo("PUBLISHED");
  }

  @Test
  void privatePresetsAreOnlyVisibleAndClonableByTheirAuthor() throws Exception {
    UUID source = UUID.randomUUID();
    ownCourse(source);
    UUID rubric = publishedModularRubric(source);
    String title = "Privada " + UUID.randomUUID();
    String presetId =
        body(mvc.perform(asHumanTeacher(post(BASE), source)
                    .header("Idempotency-Key", UUID.randomUUID().toString())
                    .content(publishBody(title, "PRIVATE", rubric, null)))
                .andExpect(status().isCreated()))
            .path("id")
            .asText();

    UUID target = UUID.randomUUID();
    JsonNode othersView =
        body(mvc.perform(asUser(get(BASE).param("q", title), OTHER_TEACHER, target)).andExpect(status().isOk()));
    assertThat(othersView.path("total").asInt()).isZero();
    mvc.perform(asUser(get(BASE + "/" + presetId), OTHER_TEACHER, target)).andExpect(status().isNotFound());
    mvc.perform(asUser(post(BASE + "/" + presetId + "/clone-to-course/" + target), OTHER_TEACHER, target)
            .header("Idempotency-Key", UUID.randomUUID().toString()))
        .andExpect(status().isNotFound());
    assertThat(rubricsInCourse(target)).isZero();

    JsonNode ownView =
        body(mvc.perform(asHumanTeacher(get(BASE).param("q", title), source)).andExpect(status().isOk()));
    assertThat(ownView.path("total").asInt()).isEqualTo(1);
    assertThat(ownView.path("items").get(0).path("golden_set_case_count").asInt()).isZero();
    JsonNode detail = body(mvc.perform(asHumanTeacher(get(BASE + "/" + presetId), source)).andExpect(status().isOk()));
    assertThat(detail.hasNonNull("golden_set_snapshot")).isFalse();

    // El autor sí puede clonar su plantilla privada; sin Golden Set no se crea ninguno.
    UUID ownTarget = UUID.randomUUID();
    ownCourse(ownTarget);
    mvc.perform(asHumanTeacher(post(BASE + "/" + presetId + "/clone-to-course/" + ownTarget), ownTarget)
            .header("Idempotency-Key", UUID.randomUUID().toString()))
        .andExpect(status().isCreated());
    assertThat(rubricsInCourse(ownTarget)).isEqualTo(1);
    assertThat(goldenSetCasesInCourse(ownTarget)).isZero();
  }

  @Test
  void cloneByANonTeacherOfTheTargetCourseIs403AndCreatesNothing() throws Exception {
    UUID source = UUID.randomUUID();
    ownCourse(source);
    String presetId =
        body(mvc.perform(asHumanTeacher(post(BASE), source)
                    .header("Idempotency-Key", UUID.randomUUID().toString())
                    .content(publishBody("Pública", "PUBLIC", publishedModularRubric(source), null)))
                .andExpect(status().isCreated()))
            .path("id")
            .asText();

    UUID target = UUID.randomUUID();
    ownCourse(target);
    // asTeacher declara la matrícula en otro curso: en el destino no es docente.
    mvc.perform(asHumanTeacher(post(BASE + "/" + presetId + "/clone-to-course/" + target), UUID.randomUUID())
            .header("Idempotency-Key", UUID.randomUUID().toString()))
        .andExpect(status().isForbidden());
    assertThat(rubricsInCourse(target)).isZero();
  }

  @Test
  void publishRejectsInvalidSourcesForeignCoursesAndBadRequests() throws Exception {
    UUID source = UUID.randomUUID();
    UUID rubric = publishedModularRubric(source);
    int before = presetCount();

    // Quien no es docente del curso de origen no puede publicar su rúbrica.
    mvc.perform(asHumanTeacher(post(BASE), UUID.randomUUID())
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .content(publishBody("T", "PUBLIC", rubric, null)))
        .andExpect(status().isForbidden());
    // Una rúbrica en borrador no se puede publicar como plantilla.
    mvc.perform(asHumanTeacher(post(BASE), source)
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .content(publishBody("T", "PUBLIC", draftModularRubric(source), null)))
        .andExpect(status().isUnprocessableEntity());
    // El Golden Set debe ser del mismo curso que la rúbrica.
    mvc.perform(asHumanTeacher(post(BASE), source)
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .content(publishBody("T", "PUBLIC", rubric, publishedGoldenSet(UUID.randomUUID(), 1))))
        .andExpect(status().isUnprocessableEntity());
    // Campos obligatorios.
    mvc.perform(asHumanTeacher(post(BASE), source)
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .content("{\"visibility\":\"PUBLIC\",\"source_rubric_version_id\":\"" + rubric + "\"}"))
        .andExpect(status().isBadRequest());
    // Sin el scope del gateway no hay identidad.
    mvc.perform(get(BASE)
            .header("X-Principal-Type", "service")
            .header("X-Service-Id", "admin-service")
            .header("X-Service-Scopes", "otro.scope"))
        .andExpect(status().isForbidden());
    assertThat(presetCount()).isEqualTo(before);

    // La misma Idempotency-Key con otro cuerpo se rechaza.
    String key = UUID.randomUUID().toString();
    mvc.perform(asHumanTeacher(post(BASE), source).header("Idempotency-Key", key)
            .content(publishBody("Uno", "PUBLIC", rubric, null)))
        .andExpect(status().isCreated());
    mvc.perform(asHumanTeacher(post(BASE), source).header("Idempotency-Key", key)
            .content(publishBody("Otro", "PUBLIC", rubric, null)))
        .andExpect(status().isUnprocessableEntity());
    assertThat(presetCount()).isEqualTo(before + 1);
  }

  /** Como {@code asTeacher}, pero con otro usuario delegado (los headers se agregan, no se pisan). */
  private MockHttpServletRequestBuilder asUser(
      MockHttpServletRequestBuilder request, UUID user, UUID courseId) {
    CURSOS_DEL_DOCENTE.clear();
    CURSOS_DEL_DOCENTE.add(courseId);
    return request
        .header("X-Principal-Type", "user")
        .header("X-User-Id", user.toString())
        .header("X-User-Roles", "TEACHER")
        .contentType(org.springframework.http.MediaType.APPLICATION_JSON);
  }

  private String publishBody(String title, String visibility, UUID rubric, UUID goldenSet) {
    return "{\"title\":\"" + title + "\",\"description\":\"Rúbrica de uso de IA\","
        + "\"author_name\":\"Ana Docente\",\"visibility\":\"" + visibility + "\","
        + "\"source_rubric_version_id\":\"" + rubric + "\""
        + (goldenSet == null ? "" : ",\"source_golden_set_version_id\":\"" + goldenSet + "\"")
        + "}";
  }

  private UUID publishedModularRubric(UUID course) {
    UUID version = modularRubric(course, "PUBLISHED");
    List<Object[]> dimensions = new ArrayList<>();
    dimensions.add(new Object[] {version, "uso_ia", "Uso de IA", 60, 0});
    dimensions.add(new Object[] {version, "reflexion", "Reflexión", 40, 1});
    jdbc.batchUpdate(
        "insert into llm.rubric_custom_dimensions (rubric_version_id, dimension_key, label, criterion,"
            + " weight, anchors, display_order) values (?, ?, ?, 'criterio', ?, '" + ANCHORS + "'::jsonb, ?)",
        dimensions);
    return version;
  }

  private UUID draftModularRubric(UUID course) {
    return modularRubric(course, "DRAFT");
  }

  /** Overlay modular por desafío, como los crea hoy el editor de rúbricas del curso. */
  private UUID modularRubric(UUID course, String state) {
    UUID family = UUID.randomUUID();
    UUID version = UUID.randomUUID();
    jdbc.update(
        "insert into llm.rubric_families (id, scope, course_id, challenge_id, next_version,"
            + " created_by_user_id, organization_id) values (?, 'CHALLENGE', ?, ?, 2, ?, 'a0000000-0000-4000-8000-000000000001')",
        family, course, UUID.randomUUID(), TEACHER);
    jdbc.update(
        "insert into llm.rubric_version_v2 (id, family_id, version_no, name, state, published_at,"
            + " rubric_kind, user_prompt, created_by_user_id) values (?, ?, 1, 'Rúbrica IA',"
            + " ?::llm.version_state, case when cast(? as text) = 'PUBLISHED' then now() end, 'MODULAR_CUSTOM',"
            + " 'Guía sin dar la solución', ?)",
        version, family, state, state, TEACHER);
    return version;
  }

  private UUID publishedGoldenSet(UUID course, int cases) {
    UUID family = UUID.randomUUID();
    UUID version = UUID.randomUUID();
    jdbc.update(
        "insert into llm.golden_set_families (id, scope, course_id, name, next_version,"
            + " created_by_user_id, organization_id) values (?, 'COURSE', ?, ?, 2, ?, 'a0000000-0000-4000-8000-000000000001')",
        family, course, "Banco " + family, TEACHER);
    jdbc.update(
        "insert into llm.golden_set_versions (id, family_id, version_no, state, published_at,"
            + " created_by_user_id) values (?, ?, 1, 'PUBLISHED', now(), ?)",
        version, family, TEACHER);
    for (int order = 0; order < cases; order++) {
      jdbc.update(
          "insert into llm.golden_set_cases (golden_set_version_id, case_order, review_state, transcript,"
              + " challenge_context, author, reference_scores) values (?, ?, 'REVIEWED',"
              + " '[{\"role\":\"STUDENT\",\"content\":\"¿cómo arranco?\"}]'::jsonb,"
              + " '{\"statement\":\"Recorrer una lista\"}'::jsonb, 'docente', '" + SCORES + "'::jsonb)",
          version, order);
    }
    return version;
  }

  private int presetCount() {
    return jdbc.queryForObject("select count(*) from llm.evaluation_presets", Integer.class);
  }

  private int rubricsInCourse(UUID course) {
    return jdbc.queryForObject(
        "select count(*) from llm.rubric_version_v2 v join llm.rubric_families f on f.id = v.family_id"
            + " where f.course_id = ?",
        Integer.class,
        course);
  }

  private int goldenSetCasesInCourse(UUID course) {
    return jdbc.queryForObject(
        "select count(*) from llm.golden_set_cases c join llm.golden_set_versions v"
            + " on v.id = c.golden_set_version_id join llm.golden_set_families f on f.id = v.family_id"
            + " where f.course_id = ?",
        Integer.class,
        course);
  }
}
