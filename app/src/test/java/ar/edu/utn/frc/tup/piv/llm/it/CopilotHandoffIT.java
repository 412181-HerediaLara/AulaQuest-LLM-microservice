package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.VersionedSkillRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseCalibrationPermissionPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillVersionPort.SkillMetadata;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.CalibrationBundleDraftService;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotException;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotHandoffService;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotSessionService;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotSessionService.DraftCommand;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotSessionService.Ref;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn.CopilotDraftJson;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotSession;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotStage;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.CaseStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.RehearsalState;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.ReviewStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.SkillsDecision;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillArtifact;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillState;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillVersion;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * Entrega del copiloto a la calibración contra Postgres real: B3 crea la rúbrica, el golden set y el
 * borrador; el ensayo se escribe aparte sin pisar nada; la sesión pasa a DONE y repetir no crea nada.
 */
class CopilotHandoffIT extends AbstractIntegrationIT {

  private static final CallerIdentity ACTOR =
      new CallerIdentity("bff", TEACHER, "req-entrega-it", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");
  private static final String CASE_COLUMNS = "case_order, transcript::text as transcript,"
      + " challenge_context::text as challenge_context, safe_metadata::text as safe_metadata, author,"
      + " reference_scores::text as reference_scores, score_justifications::text as score_justifications,"
      + " score_sources::text as score_sources, review_state";

  @Autowired private CopilotHandoffService handoffs;
  @Autowired private CopilotSessionService sessions;
  @Autowired private CopilotSessionStore store;
  @Autowired private VersionedSkillRepository skillRepository;
  @MockitoBean CourseCalibrationPermissionPort calibrationPermissions;
  @MockitoSpyBean CalibrationBundleDraftService drafts;

  @BeforeEach
  void allowCalibration() {
    lenient().when(calibrationPermissions.permissionOf(any())).thenReturn(CalibrationPermission.ALLOWED);
  }

  @Test
  void laEntregaCreaElBorradorConSusProcedenciasEnsayaSinPisarNadaYRepetirNoCreaNada() throws Exception {
    UUID course = UUID.randomUUID();
    CopilotSession session = seed(course, null, summaryDraft("COURSE", null), true);
    long revision = session.revision();

    UUID draftId = handoffs.handoff(course, session.id(), revision, ACTOR);

    // B3 creó el borrador de calibración del curso con su rúbrica y su golden set.
    assertThat(count("select count(*) from llm.calibration_drafts where draft_id = ? and course_id = ?"
        + " and target_type = 'COURSE'", draftId, course)).isEqualTo(1);
    UUID goldenSet = goldenSetOf(draftId);
    var rows = jdbc.queryForList("select " + CASE_COLUMNS + ", rehearsal_scores::text as rehearsal_scores"
        + " from llm.golden_set_cases where golden_set_version_id = ? order by case_order", goldenSet);
    assertThat(rows).hasSize(3);

    // Procedencia por caso: 0 generado y sin tocar (TARGET), 1 con una nota cambiada por el docente, 2 sin dato.
    assertThat(json.readTree((String) rows.get(0).get("score_sources")))
        .isEqualTo(json.readTree("{\"claridad\":\"TARGET\",\"autonomia\":\"TARGET\"}"));
    assertThat(json.readTree((String) rows.get(1).get("score_sources")))
        .isEqualTo(json.readTree("{\"claridad\":\"TEACHER\",\"autonomia\":\"TARGET\"}"));
    assertThat(json.readTree((String) rows.get(2).get("score_sources")))
        .isEqualTo(json.readTree("{\"claridad\":\"TEACHER\",\"autonomia\":\"TEACHER\"}"));
    // Notas de referencia: las del borrador, nunca las del ensayo.
    assertThat(json.readTree((String) rows.get(0).get("reference_scores")))
        .isEqualTo(json.readTree("{\"claridad\":50,\"autonomia\":60}"));
    assertThat(json.readTree((String) rows.get(1).get("reference_scores")))
        .isEqualTo(json.readTree("{\"claridad\":35,\"autonomia\":80}"));
    assertThat(rows).allSatisfy(row -> assertThat(row.get("author")).isEqualTo(TEACHER.toString()));
    // Ensayo vigente (DONE) escrito en su caso; los casos salteados (aunque uno guarde un ensayo viejo) quedan sin él.
    assertThat(json.readTree((String) rows.get(0).get("rehearsal_scores")))
        .isEqualTo(json.readTree("{\"claridad\":70,\"autonomia\":55}"));
    assertThat(rows.get(1).get("rehearsal_scores")).isNull();
    assertThat(rows.get(2).get("rehearsal_scores")).isNull();

    // El ensayo se escribió con updateCase: contra un golden set creado igual y sin ensayo, solo cambia esa columna.
    UUID control = controlGoldenSet();
    var controlRows = jdbc.queryForList("select " + CASE_COLUMNS + " from llm.golden_set_cases"
        + " where golden_set_version_id = ? order by case_order", control);
    for (int i = 0; i < 3; i++) {
      for (String column : List.of("transcript", "challenge_context", "safe_metadata", "author", "reference_scores",
          "score_justifications", "score_sources", "review_state")) {
        assertThat(rows.get(i).get(column)).as("caso " + i + " " + column).isEqualTo(controlRows.get(i).get(column));
      }
    }

    // La sesión quedó en DONE, con el borrador entregado en draft_meta y la revisión sumada.
    CopilotSession done = store.find(TestOrganization.ID, course, session.id()).orElseThrow();
    assertThat(done.stage()).isEqualTo(CopilotStage.DONE);
    assertThat(done.revision()).isEqualTo(revision + 1);
    assertThat(done.draftMeta().path("calibration_draft_id").asText()).isEqualTo(draftId.toString());

    // Repetir (con la revisión vieja o la nueva) devuelve el mismo borrador y no crea ni escribe nada.
    int draftsBefore = count("select count(*) from llm.calibration_drafts where course_id = ?", course);
    int familiesBefore = count("select count(*) from llm.golden_set_versions v join llm.golden_set_families f"
        + " on f.id = v.family_id where f.course_id = ?", course);
    assertThat(handoffs.handoff(course, session.id(), revision, ACTOR)).isEqualTo(draftId);
    assertThat(handoffs.handoff(course, session.id(), revision + 1, ACTOR)).isEqualTo(draftId);
    assertThat(count("select count(*) from llm.calibration_drafts where course_id = ?", course))
        .isEqualTo(draftsBefore);
    assertThat(count("select count(*) from llm.golden_set_versions v join llm.golden_set_families f"
        + " on f.id = v.family_id where f.course_id = ?", course)).isEqualTo(familiesBefore);
    assertThat(store.find(TestOrganization.ID, course, session.id()).orElseThrow().revision())
        .isEqualTo(revision + 1);

    // Las demás escrituras sobre la sesión DONE responden 409.
    ArrayNode patch = json.createArrayNode();
    patch.addObject().put("op", "set_skills_decision").put("use_skills", false);
    assertThatThrownBy(() -> sessions.patchDraft(new Ref(course, session.id(), ACTOR),
        new DraftCommand(revision + 1, patch, UUID.randomUUID())))
        .isInstanceOfSatisfying(CopilotException.Conflict.class,
            e -> assertThat(e.code()).isEqualTo("COPILOT_REVISION_CONFLICT"));

    saveExample(course, session.id(), revision);
  }

  @Test
  void laEntregaDejaEnElBorradorLasSkillsElegidasYConSkipNinguna() {
    UUID course = UUID.randomUUID();
    String key = "it-hand-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    UUID catalogVersion = seedCatalogSkill(key);
    try {
      ObjectNode bundle = summaryDraft("COURSE", null);
      ((ArrayNode) bundle.get("skills")).addObject().put("key", key);
      ((ArrayNode) bundle.get("skills")).addObject().put("name", "Guía en línea")
          .put("markdown", "# Guía\n\nPedí ayuda con el error exacto.");
      CopilotSession used = seed(course, null, bundle, true, SkillsDecision.USE);

      UUID draftId = handoffs.handoff(course, used.id(), used.revision(), ACTOR);

      List<Map<String, Object>> skills = jdbc.queryForList("select skill_version_id, execution_order"
          + " from llm.calibration_draft_skills where draft_id = ? order by execution_order", draftId);
      assertThat(skills).hasSize(2);
      assertThat(skills.get(0).get("skill_version_id")).isEqualTo(catalogVersion);
      assertThat(skills.get(1).get("skill_version_id")).isNotEqualTo(catalogVersion);

      // Con SKIP el borrador queda sin skills aunque el bundle de la sesión las conserve.
      UUID other = UUID.randomUUID();
      ObjectNode withSkills = summaryDraft("COURSE", null);
      ((ArrayNode) withSkills.get("skills")).addObject().put("key", key);
      CopilotSession skipped = seed(other, null, withSkills, true, SkillsDecision.SKIP);

      UUID skippedDraft = handoffs.handoff(other, skipped.id(), skipped.revision(), ACTOR);

      assertThat(count("select count(*) from llm.calibration_draft_skills where draft_id = ?", skippedDraft))
          .isZero();
    } finally {
      jdbc.update("delete from llm.calibration_draft_skills where skill_version_id in (select skill_version_id"
          + " from llm.evaluator_skill_versions v join llm.evaluator_skill_artifacts a on a.artifact_id ="
          + " v.artifact_id where a.skill_key = ?)", key);
      // La skill del catálogo no puede quedar: otros ITs cuentan el catálogo compartido.
      jdbc.update("delete from llm.evaluator_skill_versions where artifact_id in (select artifact_id from"
          + " llm.evaluator_skill_artifacts where skill_key = ?)", key);
      jdbc.update("delete from llm.evaluator_skill_artifacts where skill_key = ?", key);
    }
  }

  private UUID seedCatalogSkill(String key) {
    SkillArtifact artifact = skillRepository.saveArtifact(
        new SkillArtifact(UUID.randomUUID(), key, "MARKDOWN", Instant.now()));
    SkillVersion version = skillRepository.saveVersion(new SkillVersion(UUID.randomUUID(), artifact.artifactId(), 1,
        "# Pauta\nPedí ayuda con el error exacto.", "c".repeat(64), SkillState.AVAILABLE, TEACHER, Instant.now(),
        Instant.now(), null));
    skillRepository.updateMetadata(key, new SkillMetadata("Pauta", "Descripción", "PUBLIC"));
    return version.skillVersionId();
  }

  @Test
  void laEntregaConEtapaIncompletaOConRevisionViejaNoCreaNada() {
    UUID course = UUID.randomUUID();
    CopilotSession notApproved = seed(course, null, summaryDraft("COURSE", null), false);

    assertThatThrownBy(() -> handoffs.handoff(course, notApproved.id(), notApproved.revision(), ACTOR))
        .isInstanceOfSatisfying(CopilotException.Conflict.class, e -> {
          assertThat(e.code()).isEqualTo("COPILOT_STAGE_INCOMPLETE");
          assertThat(e.errors()).extracting(CopilotException.Violation::code).contains("SUMMARY_APPROVED");
        });

    CopilotSession approved = seed(UUID.randomUUID(), null, summaryDraft("COURSE", null), true);
    assertThatThrownBy(() -> handoffs.handoff(approved.courseCohortId(), approved.id(), approved.revision() + 3, ACTOR))
        .isInstanceOfSatisfying(CopilotException.Conflict.class,
            e -> assertThat(e.code()).isEqualTo("COPILOT_REVISION_CONFLICT"));

    assertThat(count("select count(*) from llm.calibration_drafts where course_id in (?, ?)", course,
        approved.courseCohortId())).isZero();
    assertThat(store.find(TestOrganization.ID, approved.courseCohortId(), approved.id()).orElseThrow().stage())
        .isEqualTo(CopilotStage.SUMMARY);
  }

  @Test
  void laEntregaDeUnDesafioConRubricaPropiaCreaElBorradorDelDesafio() {
    UUID course = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    CopilotSession session = seed(course, challenge, summaryDraft("CHALLENGE", challenge), true);

    UUID draftId = handoffs.handoff(course, session.id(), session.revision(), ACTOR);

    assertThat(count("select count(*) from llm.calibration_drafts where draft_id = ? and course_id = ?"
        + " and target_type = 'CHALLENGE' and challenge_id = ?", draftId, course, challenge)).isEqualTo(1);
    CopilotSession done = store.find(TestOrganization.ID, course, session.id()).orElseThrow();
    assertThat(done.stage()).isEqualTo(CopilotStage.DONE);
    assertThat(done.draftMeta().path("calibration_draft_id").asText()).isEqualTo(draftId.toString());
    assertThat(handoffs.handoff(course, session.id(), session.revision(), ACTOR)).isEqualTo(draftId);
  }

  @Test
  void unaSkillQueB3RechazaDaVeintidosPorRutaSinCrearNadaNiPasarADone() throws Exception {
    UUID course = UUID.randomUUID();
    // Una skill en línea con un enlace externo (el sanitizador la rechaza) y una de catálogo sin versión publicada.
    for (ObjectNode skill : List.of(
        json.createObjectNode().put("name", "Guía").put("markdown", "# Guía\n\n[ver](https://externo.example/x)"),
        json.createObjectNode().put("key", "skill-que-no-existe-en-el-catalogo"))) {
      ObjectNode bundle = summaryDraft("COURSE", null);
      ((ArrayNode) bundle.get("skills")).add(skill);
      CopilotSession session = seed(course, null, bundle, true, SkillsDecision.USE);

      String body = mvc.perform(asHumanTeacher(post("/api/llm/courses/" + course + "/calibration-copilot/sessions/"
              + session.id() + "/handoff"), course).content("{\"revision\":" + session.revision() + "}"))
          .andExpect(status().isUnprocessableEntity()).andReturn().getResponse().getContentAsString();

      assertThat(json.readTree(body).path("errors")).isNotEmpty();
      assertThat(body).contains("skills");
      assertThat(count("select count(*) from llm.calibration_drafts where course_id = ?", course)).isZero();
      assertThat(count("select count(*) from llm.rubric_families where course_id = ?", course)).isZero();
      CopilotSession same = store.find(TestOrganization.ID, course, session.id()).orElseThrow();
      assertThat(same.stage()).isEqualTo(CopilotStage.SUMMARY);
      assertThat(same.revision()).isEqualTo(session.revision());
      store.delete(TestOrganization.ID, course, session.id());
    }
  }

  // Un golden set creado por B3 con el mismo bundle y sin ensayo, para comparar columna por columna.
  private UUID controlGoldenSet() {
    UUID course = UUID.randomUUID();
    ownCourse(course);
    CURSOS_DEL_DOCENTE.add(course);
    ObjectNode bundle = summaryDraft("COURSE", null);
    UUID draft = drafts.create(course, UUID.randomUUID(), bundle, ACTOR).draftId();
    return goldenSetOf(draft);
  }

  private UUID goldenSetOf(UUID draft) {
    return jdbc.queryForObject("select resource_version_id from llm.calibration_draft_resources"
        + " where draft_id = ? and resource_kind = 'GOLDEN_SET'", UUID.class, draft);
  }

  // Guarda el bundle que recibió B3 para el reporte (target/, ignorado por git).
  private void saveExample(UUID course, UUID sessionId, long revision) throws Exception {
    ArgumentCaptor<JsonNode> bundle = ArgumentCaptor.forClass(JsonNode.class);
    UUID key = UUID.nameUUIDFromBytes(("copilot-handoff:" + sessionId + ":" + revision)
        .getBytes(java.nio.charset.StandardCharsets.UTF_8));
    verify(drafts).create(eq(course), eq(key), bundle.capture(), any());
    Path target = Path.of("target", "copilot-handoff-bundle-example.json");
    Files.createDirectories(target.getParent());
    Files.writeString(target, json.writerWithDefaultPrettyPrinter().writeValueAsString(bundle.getValue()));
  }

  private int count(String sql, Object... args) {
    Integer total = jdbc.queryForObject(sql, Integer.class, args);
    return total == null ? 0 : total;
  }

  // Sesión en SUMMARY guardada por el store, con el borrador y el estado de casos dados.
  private CopilotSession seed(UUID course, UUID challenge, ObjectNode bundle, boolean summaryApproved) {
    return seed(course, challenge, bundle, summaryApproved, SkillsDecision.SKIP);
  }

  private CopilotSession seed(UUID course, UUID challenge, ObjectNode bundle, boolean summaryApproved,
      SkillsDecision decision) {
    ownCourse(course);
    CURSOS_DEL_DOCENTE.add(course);
    Instant now = Instant.now();
    CopilotDraftMeta meta = new CopilotDraftMeta(List.of(
        new CaseStatus(0, ReviewStatus.CONFIRMED, RehearsalState.DONE, Map.of("claridad", 70, "autonomia", 55)),
        new CaseStatus(1, ReviewStatus.CONFIRMED, RehearsalState.SKIPPED, Map.of("claridad", 5, "autonomia", 5)),
        new CaseStatus(2, ReviewStatus.CONFIRMED, RehearsalState.SKIPPED, null)),
        decision, summaryApproved, challenge != null, List.of());
    CopilotSession fresh = new CopilotSession(UUID.randomUUID(), TestOrganization.ID, course, challenge, TEACHER,
        CopilotStage.SUMMARY, bundle, CopilotDraftJson.toJson(meta, null, List.of()), 12, 3, now, now,
        CopilotPolicy.expiresAfter(now));
    return store.createOrGetActive(fresh).session();
  }

  // Bundle v2 que arma el copiloto: dos dimensiones con niveles y tres casos. El 0 es generado y sin tocar
  // (TARGET), el 1 tiene la nota de claridad cambiada por el docente y el 2 no declara procedencia.
  private ObjectNode summaryDraft(String kind, UUID challenge) {
    ObjectNode root = json.createObjectNode();
    root.put("schema_version", 2);
    root.put("kind", kind);
    if (challenge != null) {
      root.put("challenge_id", challenge.toString());
    }
    ArrayNode dimensions = root.putArray("dimensions");
    dimension(dimensions, "claridad", "Claridad", 40, "Explica el problema con sus palabras");
    dimension(dimensions, "autonomia", "Autonomía", 60, "Intenta antes de pedir ayuda");
    root.putArray("skills");
    ArrayNode cases = root.putArray("golden_cases");
    goldenCase(cases, "LOW", 50, 60, "TARGET", "TARGET");
    goldenCase(cases, "MEDIUM", 35, 80, "TEACHER", "TARGET");
    goldenCase(cases, "HIGH", 90, 10, null, null);
    return root;
  }

  private void dimension(ArrayNode dimensions, String key, String name, int weight, String description) {
    ObjectNode dimension = dimensions.addObject().put("key", key).put("name", name).put("weight", weight)
        .put("description", description);
    ObjectNode levels = dimension.putObject("levels");
    for (String level : List.of("low", "medium", "high")) {
      levels.putObject(level).put("behavior", "Conducta " + level + " de " + key)
          .put("example", "Ejemplo " + level + " de " + key);
    }
  }

  private void goldenCase(ArrayNode cases, String level, int claridad, int autonomia, String claridadSource,
      String autonomiaSource) {
    ObjectNode golden = cases.addObject().put("level_hint", level);
    ArrayNode transcript = golden.putArray("transcript");
    transcript.addObject().put("role", "STUDENT").put("content", "No entiendo el ejercicio.");
    transcript.addObject().put("role", "TUTOR").put("content", "¿Qué parte te cuesta?");
    golden.putObject("reference_scores").put("claridad", claridad).put("autonomia", autonomia);
    golden.putObject("score_justifications").put("claridad", "Se explica a medias.")
        .put("autonomia", "Pide ayuda enseguida.");
    if (claridadSource != null) {
      golden.putObject("score_source").put("claridad", claridadSource).put("autonomia", autonomiaSource);
    }
  }
}
