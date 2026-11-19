package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseCalibrationPermissionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Edición del borrador antes de calibrar, contra Postgres real: guardar criterios y casos (2xx), errores por
 * campo (422) sin tocar nada, revisión desactualizada y borrador ya calibrado (409).
 */
class CalibrationDraftReviewIT extends AbstractIntegrationIT {
  private static final String COURSES = "/api/llm/courses/";

  @MockitoBean CourseCalibrationPermissionPort calibrationPermissions;

  @BeforeEach
  void allowCalibration() {
    lenient().when(calibrationPermissions.permissionOf(any())).thenReturn(CalibrationPermission.ALLOWED);
  }

  private static String path(UUID course, String tail) {
    return COURSES + course + "/" + tail;
  }

  /** Crea el borrador con el bundle de curso del fixture (3 criterios, 3 casos) y lo devuelve. */
  private JsonNode created(UUID course) throws Exception {
    ObjectNode root = (ObjectNode) json.readTree(
        CalibrationDraftReviewIT.class.getResourceAsStream("/bundle/rubric-bundle-v2-course.json"));
    ArrayNode dimensions = (ArrayNode) root.get("dimensions");
    JsonNode levels = dimensions.get(0).get("levels");
    dimensions.forEach(d -> {
      if (!d.has("levels")) {
        ((ObjectNode) d).set("levels", levels);
      }
    });
    root.set("skills", json.createArrayNode().add(json.createObjectNode()
        .put("name", "Tono").put("markdown", "# Tono\n\nRespondé con preguntas guía.")));
    ((ObjectNode) root.get("context")).put("rubric_name", "Rúbrica editable " + course);
    return body(mvc.perform(asHumanTeacher(post(path(course, "calibration-bundles")), course)
        .header("Idempotency-Key", UUID.randomUUID().toString()).header("X-Request-Id", "req-create")
        .content(root.toString())).andExpect(status().isCreated()));
  }

  private ResultActions save(UUID course, UUID draft, String tail, Object body) throws Exception {
    return mvc.perform(asHumanTeacher(put(path(course, "calibration-drafts/" + draft + "/review/" + tail)), course)
        .header("X-Request-Id", "req-review").content(json.writeValueAsString(body)));
  }

  private ObjectNode rubricBody(long revision, UUID course, UUID rubric) throws Exception {
    JsonNode pack = body(mvc.perform(asHumanTeacher(get(path(course, "rubric-packs/" + rubric)), course))
        .andExpect(status().isOk()));
    ArrayNode dimensions = json.createArrayNode();
    for (JsonNode d : pack.path("dimensions")) {
      ObjectNode dimension = dimensions.addObject().put("key", d.path("key").asText())
          .put("name", d.path("label").asText()).put("description", d.path("criterion").asText())
          .put("weight", d.path("weight").decimalValue());
      ObjectNode levels = dimension.putObject("levels");
      for (String level : new String[] {"low", "medium", "high"}) {
        JsonNode a = d.path("anchors").path(level);
        levels.putObject(level).put("behavior", a.path("behavior").asText()).put("example", a.path("example").asText())
            .put("reference_score", a.path("reference_score").asInt());
      }
    }
    return json.createObjectNode().put("revision", revision).set("dimensions", dimensions);
  }

  private long revisionOf(UUID course, UUID draft) throws Exception {
    return body(mvc.perform(asHumanTeacher(get(path(course, "calibration-drafts/" + draft)), course)
        .header("X-Request-Id", "req-read"))
        .andExpect(status().isOk())).path("revision").asLong();
  }

  private JsonNode firstCase(UUID course, UUID golden) throws Exception {
    return body(mvc.perform(asHumanTeacher(get(path(course, "golden-sets/" + golden)), course))
        .andExpect(status().isOk())).path("cases").get(0);
  }

  private ObjectNode caseBody(long revision, JsonNode current) {
    ObjectNode body = json.createObjectNode().put("revision", revision);
    ArrayNode turns = body.putArray("transcript");
    current.path("transcript").forEach(t -> turns.addObject().put("role", t.path("role").asText())
        .put("content", t.path("content").asText()));
    body.set("reference_scores", current.path("reference_scores").deepCopy());
    ObjectNode reasons = body.putObject("score_justifications");
    current.path("score_justifications").fields().forEachRemaining(e -> reasons.put(e.getKey(), e.getValue().asText()));
    return body;
  }

  /** Guardar criterios: 200, cambia lo editado, avanza la revisión del borrador y deja la rúbrica en borrador. */
  @Test
  void savingTheRubricPersistsTheEditsAndAdvancesTheRevision() throws Exception {
    UUID course = UUID.randomUUID();
    JsonNode created = created(course);
    UUID draft = UUID.fromString(created.path("draft_id").asText());
    UUID rubric = UUID.fromString(created.path("rubric_version_id").asText());
    long before = revisionOf(course, draft);

    ObjectNode edit = rubricBody(before, course, rubric);
    ArrayNode dimensions = (ArrayNode) edit.get("dimensions");
    ((ObjectNode) dimensions.get(0)).put("name", "Autonomía al resolver").put("description", "Línea uno.\nLínea dos.");
    ((ObjectNode) dimensions.get(0).get("levels").get("high")).put("behavior", "Resuelve solo y lo explica.");
    int sum = 0;
    for (int i = 0; i < dimensions.size(); i++) {
      int weight = i == 0 ? 50 : 25;
      ((ObjectNode) dimensions.get(i)).put("weight", weight);
      sum += weight;
    }
    assertThat(sum).isEqualTo(100);

    var saved = body(save(course, draft, "rubric", edit).andExpect(status().isOk()));
    assertThat(saved.path("revision").asLong()).isEqualTo(before + 1);
    assertThat(revisionOf(course, draft)).isEqualTo(before + 1);
    var pack = body(mvc.perform(asHumanTeacher(get(path(course, "rubric-packs/" + rubric)), course))
        .andExpect(status().isOk()));
    assertThat(pack.path("state").asText()).isEqualTo("DRAFT");
    assertThat(pack.path("dimensions").get(0).path("label").asText()).isEqualTo("Autonomía al resolver");
    assertThat(pack.path("dimensions").get(0).path("criterion").asText()).contains("Línea dos.");
    assertThat(pack.path("dimensions").get(0).path("weight").decimalValue().intValue()).isEqualTo(50);
  }

  /** Pesos que no suman 100, un texto largo o una clave nueva: 422 con un error por campo y nada cambia. */
  @Test
  void anInvalidRubricAnswers422WithOneErrorPerFieldAndChangesNothing() throws Exception {
    UUID course = UUID.randomUUID();
    JsonNode created = created(course);
    UUID draft = UUID.fromString(created.path("draft_id").asText());
    UUID rubric = UUID.fromString(created.path("rubric_version_id").asText());
    long before = revisionOf(course, draft);

    ObjectNode edit = rubricBody(before, course, rubric);
    ArrayNode dimensions = (ArrayNode) edit.get("dimensions");
    ((ObjectNode) dimensions.get(0)).put("weight", 90);
    ((ObjectNode) dimensions.get(1)).put("description", "x".repeat(1001));
    ((ObjectNode) dimensions.get(2).get("levels").get("low")).put("example", "y".repeat(1001));

    var problem = body(save(course, draft, "rubric", edit).andExpect(status().isUnprocessableEntity()));
    String fields = problem.path("errors").toString();
    assertThat(fields).contains("WEIGHTS_SUM_INVALID").contains("/dimensions/1/description")
        .contains("/dimensions/2/levels/low/example");
    assertThat(revisionOf(course, draft)).isEqualTo(before);

    ObjectNode renamed = rubricBody(before, course, rubric);
    ((ObjectNode) renamed.get("dimensions").get(0)).put("key", "otra_clave");
    assertThat(body(save(course, draft, "rubric", renamed).andExpect(status().isUnprocessableEntity()))
        .path("errors").toString()).contains("KEYS_CHANGED");
  }

  /** Guardar un caso: la conversación editada, la nota que cambia pasa a ser del docente y la revisión avanza. */
  @Test
  void savingACaseReplacesTheConversationAndMarksTheChangedScoreAsTheTeachers() throws Exception {
    UUID course = UUID.randomUUID();
    JsonNode created = created(course);
    UUID draft = UUID.fromString(created.path("draft_id").asText());
    UUID golden = UUID.fromString(created.path("golden_set_version_id").asText());
    JsonNode current = firstCase(course, golden);
    UUID caseId = UUID.fromString(current.path("id").asText());
    long before = revisionOf(course, draft);

    ObjectNode edit = caseBody(before, current);
    ((ArrayNode) edit.get("transcript")).addObject().put("role", "STUDENT").put("content", "Ahora lo intento solo.\nGracias.");
    ((ObjectNode) edit.get("reference_scores")).put("claridad", 55);
    ((ObjectNode) edit.get("score_justifications")).put("claridad", "Se explicó mejor.");

    var saved = body(save(course, draft, "cases/" + caseId, edit).andExpect(status().isOk()));
    assertThat(saved.path("revision").asLong()).isEqualTo(before + 1);
    JsonNode after = firstCase(course, golden);
    assertThat(after.path("transcript")).hasSize(current.path("transcript").size() + 1);
    assertThat(after.path("reference_scores").path("claridad").asInt()).isEqualTo(55);
    assertThat(after.path("score_sources").path("claridad").asText()).isEqualTo("TEACHER");
    assertThat(after.path("score_sources").path("precision_tecnica").asText())
        .isEqualTo(current.path("score_sources").path("precision_tecnica").asText());
    assertThat(after.path("score_justifications").path("claridad").asText()).isEqualTo("Se explicó mejor.");
  }

  /** Un caso inválido (un solo turno, nota fuera de rango, justificación larga): 422 por campo y nada cambia. */
  @Test
  void anInvalidCaseAnswers422WithOneErrorPerFieldAndChangesNothing() throws Exception {
    UUID course = UUID.randomUUID();
    JsonNode created = created(course);
    UUID draft = UUID.fromString(created.path("draft_id").asText());
    UUID golden = UUID.fromString(created.path("golden_set_version_id").asText());
    JsonNode current = firstCase(course, golden);
    UUID caseId = UUID.fromString(current.path("id").asText());
    long before = revisionOf(course, draft);

    ObjectNode edit = caseBody(before, current);
    ((ArrayNode) edit.get("transcript")).remove(1);
    ((ObjectNode) edit.get("reference_scores")).put("claridad", 101);
    ((ObjectNode) edit.get("score_justifications")).put("autonomia", "z".repeat(2001));

    String fields = body(save(course, draft, "cases/" + caseId, edit).andExpect(status().isUnprocessableEntity()))
        .path("errors").toString();
    assertThat(fields).contains("/transcript").contains("/reference_scores/claridad")
        .contains("/score_justifications/autonomia");
    assertThat(revisionOf(course, draft)).isEqualTo(before);
    assertThat(firstCase(course, golden).path("reference_scores")).isEqualTo(current.path("reference_scores"));
  }

  /** Un guardado con una revisión vieja (otra pestaña guardó antes) responde 409 y no toca nada. */
  @Test
  void aStaleRevisionAnswers409() throws Exception {
    UUID course = UUID.randomUUID();
    JsonNode created = created(course);
    UUID draft = UUID.fromString(created.path("draft_id").asText());
    UUID rubric = UUID.fromString(created.path("rubric_version_id").asText());
    long before = revisionOf(course, draft);
    save(course, draft, "rubric", rubricBody(before, course, rubric)).andExpect(status().isOk());

    save(course, draft, "rubric", rubricBody(before, course, rubric)).andExpect(status().isConflict());
    assertThat(revisionOf(course, draft)).isEqualTo(before + 1);
  }

  /** Con el borrador ya calibrado, ni los criterios ni los casos se editan: 409. */
  @Test
  void aCalibratedDraftCannotBeEdited() throws Exception {
    UUID course = UUID.randomUUID();
    JsonNode created = created(course);
    UUID draft = UUID.fromString(created.path("draft_id").asText());
    UUID rubric = UUID.fromString(created.path("rubric_version_id").asText());
    UUID golden = UUID.fromString(created.path("golden_set_version_id").asText());
    JsonNode current = firstCase(course, golden);
    long before = revisionOf(course, draft);
    jdbc.update("update llm.calibration_drafts set state = 'CONSUMED', consumed_at = now() where draft_id = ?", draft);

    save(course, draft, "rubric", rubricBody(before, course, rubric)).andExpect(status().isConflict());
    save(course, draft, "cases/" + current.path("id").asText(), caseBody(before, current))
        .andExpect(status().isConflict());
  }

  /** Un caso que no es del borrador responde 404. */
  @Test
  void aCaseThatIsNotInTheDraftIsNotFound() throws Exception {
    UUID course = UUID.randomUUID();
    JsonNode created = created(course);
    UUID draft = UUID.fromString(created.path("draft_id").asText());
    UUID golden = UUID.fromString(created.path("golden_set_version_id").asText());
    ObjectNode edit = caseBody(revisionOf(course, draft), firstCase(course, golden));
    save(course, draft, "cases/" + UUID.randomUUID(), edit).andExpect(status().isNotFound());
  }
}
