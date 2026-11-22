package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.AuthoringJobRunner;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotException;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotHandoffService;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotSessionService;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotSessionService.DraftCommand;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotSessionService.Ref;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases.CopilotCaseService;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn.CopilotDraftJson;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.copilot.CopilotViews;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotSession;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotStage;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurn;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurnStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta;
import ar.edu.utn.frc.tup.piv.llm.provider.fake.FakeProviderAdapter;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;

/**
 * El copiloto entrega un desafío, de punta a punta contra Postgres real: sesión de desafío, casos con las claves de la
 * rúbrica del curso, entrega por B3, corrida con el proveedor local y aprobación. Rige solo el desafío y el curso
 * queda igual. También el curso sin calibración activa, la rúbrica propia y el desafío congelado.
 */
@Import(TestCourseOwnershipConfiguration.class)
class CopilotChallengeFlowIT extends AbstractBundleCalibrationIT {

  private static final CallerIdentity ACTOR =
      new CallerIdentity("bff", TEACHER, "req-desafio-it", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");

  @Autowired private AuthoringJobRunner runner;
  @Autowired private CopilotSessionService sessions;
  @Autowired private CopilotCaseService cases;
  @Autowired private CopilotHandoffService handoffs;
  @Autowired private CopilotSessionStore store;

  /** Referencia por marca de caso (CASO-COP-&lt;orden&gt;): la nota que el proveedor local responde a ese caso. */
  private volatile Map<String, Map<String, Integer>> referenceByMark = Map.of();

  @BeforeEach
  void copilotModel() {
    seedFakeFunctionAssignment("calibration_copilot", FakeProviderAdapter.CALIBRATION_COPILOT_MODEL_ID);
  }

  /** Sesión de desafío que hereda la rúbrica: casos con las claves del curso, entrega, corrida y alcance. */
  @Test
  void aChallengeSessionInheritingTheRubricIsDeliveredCalibratedAndGovernsOnlyTheChallenge() throws Exception {
    UUID course = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    UUID courseRun = calibrateCourse(course);
    UUID courseRubric = rubricOf(courseRun);

    var created = sessions.createOrResume(course, challenge, ACTOR);
    UUID sid = created.snapshot().session().id();
    Ref ref = new Ref(course, sid, ACTOR);
    var view = CopilotViews.session(created.snapshot());
    assertThat(view.ownRubric()).isFalse();
    assertThat(view.courseCalibrationActive()).isTrue();
    assertThat(view.challengeFrozen()).isFalse();
    JsonNode draft = created.snapshot().session().bundleDraft();
    assertThat(keysOf(draft.path("dimensions"))).containsExactlyInAnyOrder("autonomia", "claridad");
    assertThat(draft.at("/dimensions/0/levels/low/behavior").asText()).isNotBlank();

    drain();
    long revision = sessions.get(course, sid, ACTOR).session().revision();
    for (String stage : List.of("FOCUS", "CRITERIA", "SKILLS", "CASES")) {
      var moved = sessions.changeStage(ref, stage, revision);
      assertThat(moved.session().stage().name()).isEqualTo(stage);
      drain();
      revision = sessions.get(course, sid, ACTOR).session().revision();
    }

    // La rúbrica del curso no se edita desde el desafío.
    ArrayNode edit = json.createArrayNode();
    edit.addObject().put("op", "upsert_dimension").put("key", "claridad").put("name", "Otra").put("weight", 50)
        .put("description", "Otra descripción");
    long beforeEdit = revision;
    assertThatThrownBy(() -> sessions.patchDraft(ref, new DraftCommand(beforeEdit, edit, UUID.randomUUID())))
        .isInstanceOfSatisfying(CopilotException.Validation.class,
            e -> assertThat(e.errors()).extracting(CopilotException.Violation::code).contains("RUBRIC_INHERITED"));

    // Casos generados: usan las claves de la rúbrica del curso.
    CopilotSession inCases = sessions.owned(course, sid, ACTOR);
    CopilotTurn generate = cases.generate(inCases, revision,
        // Seis casos con 2 objetivos bajos, 2 medios y 2 altos por criterio (cobertura de niveles).
        List.of(Map.of("autonomia", 80, "claridad", 80), Map.of("autonomia", 20, "claridad", 20),
            Map.of("autonomia", 50, "claridad", 50), Map.of("autonomia", 50, "claridad", 80),
            Map.of("autonomia", 20, "claridad", 20), Map.of("autonomia", 80, "claridad", 50)),
        ACTOR, UUID.randomUUID());
    drain();
    assertThat(sessions.turn(course, sid, generate.id(), ACTOR).turn().status())
        .isEqualTo(CopilotTurnStatus.SUCCEEDED);
    CopilotSession generated = store.find(TestOrganization.ID, course, sid).orElseThrow();
    JsonNode goldenCases = generated.bundleDraft().path("golden_cases");
    assertThat(goldenCases).hasSize(6);
    for (JsonNode golden : goldenCases) {
      assertThat(golden.path("reference_scores").fieldNames()).toIterable()
          .containsExactlyInAnyOrder("autonomia", "claridad");
    }

    // Confirmar, saltear el ensayo, llegar al resumen y aprobarlo.
    revision = generated.revision();
    ArrayNode judgment = json.createArrayNode();
    for (int i = 0; i < 6; i++) {
      judgment.addObject().put("op", "confirm_case_notes").put("case", i);
      judgment.addObject().put("op", "skip_rehearsal").put("case", i);
    }
    revision = sessions.patchDraft(ref, new DraftCommand(revision, judgment, UUID.randomUUID())).session()
        .revision();
    for (String stage : List.of("REHEARSAL", "SUMMARY")) {
      sessions.changeStage(ref, stage, revision);
      drain();
      revision = sessions.get(course, sid, ACTOR).session().revision();
    }
    ArrayNode approve = json.createArrayNode();
    approve.addObject().put("op", "approve_summary");
    revision = sessions.patchDraft(ref, new DraftCommand(revision, approve, UUID.randomUUID())).session()
        .revision();

    // Entrega: B3 hereda la rúbrica del curso, sin crear otra.
    long families = count("select count(*) from llm.rubric_families where course_id = ?", course);
    UUID draftId = handoffs.handoff(course, sid, revision, ACTOR);
    assertThat(store.find(TestOrganization.ID, course, sid).orElseThrow().stage()).isEqualTo(CopilotStage.DONE);
    assertThat(count("select count(*) from llm.rubric_families where course_id = ?", course)).isEqualTo(families);
    assertThat(jdbc.queryForObject("select resource_version_id from llm.calibration_draft_resources"
        + " where draft_id = ? and resource_kind = 'RUBRIC'", UUID.class, draftId)).isEqualTo(courseRubric);
    assertThat(handoffs.handoff(course, sid, revision, ACTOR)).as("repetirla devuelve el mismo borrador")
        .isEqualTo(draftId);

    // Corrida con el proveedor local: aprueba y rige el desafío; el curso queda igual.
    // Las conversaciones del copiloto son iguales entre casos: cada uno lleva su marca y el proveedor responde la
    // referencia de ESE caso, como un evaluador perfecto (25, 60 y 90 según el nivel pedido).
    markCasesForProvider(draftId);
    UUID run = launchAndRun(course, json.createObjectNode().put("draft_id", draftId.toString()), COURSE_DIMENSIONS);
    assertThat(stateOf(run)).isEqualTo("PASSED");
    assertThat(assignedRun(challenge)).isEqualTo(run);
    assertThat(activeRunOf(course)).isEqualTo(courseRun);
    assertThat(rubricOf(run)).isEqualTo(courseRubric);

    // El copiloto avisa cuando el desafío ya está congelado.
    assertThat(CopilotViews.session(sessions.get(course, sid, ACTOR)).challengeFrozen()).isFalse();
    jdbc.update("update llm.challenge_calibration_assignments set first_attempt_id = ?, locked_at = now()"
        + " where challenge_id = ?", UUID.randomUUID(), challenge);
    assertThat(CopilotViews.session(sessions.get(course, sid, ACTOR)).challengeFrozen()).isTrue();
  }

  /** Un curso sin calibración activa: la sesión nace con rúbrica propia y no deja elegir heredar. */
  @Test
  void aCourseWithoutAnActiveCalibrationStartsWithItsOwnRubricAndCannotInherit() throws Exception {
    UUID course = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();

    var created = sessions.createOrResume(course, challenge, ACTOR);
    UUID sid = created.snapshot().session().id();
    var view = CopilotViews.session(created.snapshot());
    assertThat(view.ownRubric()).isTrue();
    assertThat(view.courseCalibrationActive()).isFalse();
    assertThat(created.snapshot().session().bundleDraft().path("dimensions")).isEmpty();

    ArrayNode inherit = json.createArrayNode();
    inherit.addObject().put("op", "set_scope").put("kind", "CHALLENGE").put("challenge_id", challenge.toString())
        .put("own_rubric", false);
    Ref ref = new Ref(course, sid, ACTOR);
    long createdRevision = created.snapshot().session().revision();
    assertThatThrownBy(() -> sessions.patchDraft(ref, new DraftCommand(createdRevision, inherit, UUID.randomUUID())))
        .isInstanceOfSatisfying(CopilotException.Validation.class, e -> assertThat(e.errors())
            .extracting(CopilotException.Violation::code).contains("CHALLENGE_RUBRIC_NOT_INHERITABLE"));
    CopilotSession same = store.find(TestOrganization.ID, course, sid).orElseThrow();
    assertThat(same.revision()).isEqualTo(createdRevision);
    assertThat(CopilotDraftJson.metaOf(same.draftMeta()).ownRubric()).isTrue();
  }

  /** Si de todos modos llega una entrega que hereda sin calibración activa, B3 la rechaza: 422 con la ruta. */
  @Test
  void aHandoffThatInheritsWithoutAnActiveCalibrationIs422AtDimensionsAndLeavesNothing() throws Exception {
    UUID course = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    ownCourse(course);
    CURSOS_DEL_DOCENTE.add(course);
    CopilotSession session = seedSummary(course, challenge, false, SkillsMode.INHERIT);

    String body = mvc.perform(asHumanTeacher(post("/api/llm/courses/" + course + "/calibration-copilot/sessions/"
            + session.id() + "/handoff"), course).content("{\"revision\":" + session.revision() + "}"))
        .andExpect(status().isUnprocessableEntity()).andReturn().getResponse().getContentAsString();

    assertThat(body).contains("CHALLENGE_RUBRIC_NOT_INHERITABLE").contains("dimensions");
    assertThat(count("select count(*) from llm.calibration_drafts where course_id = ?", course)).isZero();
    CopilotSession same = store.find(TestOrganization.ID, course, session.id()).orElseThrow();
    assertThat(same.stage()).isEqualTo(CopilotStage.SUMMARY);
    assertThat(same.revision()).isEqualTo(session.revision());
  }

  /** Rúbrica propia y skills reemplazadas: crea su pack, que no figura en la lista del curso, y rige al desafío. */
  @Test
  void aChallengeWithItsOwnRubricAndReplacedSkillsIsDeliveredAndKeepsTheCourseList() throws Exception {
    UUID course = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    UUID courseRun = calibrateCourse(course);
    List<UUID> courseSkills = snapshotSkillsOf(courseRun);
    CopilotSession session = seedSummary(course, challenge, true, SkillsMode.REPLACE);

    UUID draftId = handoffs.handoff(course, session.id(), session.revision(), ACTOR);
    UUID run = launchAndRun(course, json.createObjectNode().put("draft_id", draftId.toString()), OWN_DIMENSIONS);

    assertThat(stateOf(run)).isEqualTo("PASSED");
    assertThat(assignedRun(challenge)).isEqualTo(run);
    assertThat(activeRunOf(course)).isEqualTo(courseRun);
    assertThat(rubricOf(run)).isNotEqualTo(rubricOf(courseRun));
    assertThat(snapshotSkillsOf(run)).hasSize(1).doesNotContainAnyElementsOf(courseSkills);
    var list = body(mvc.perform(asHumanTeacher(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
        .get("/api/llm/courses/" + course + "/rubric-packs"), course)).andExpect(status().isOk()));
    assertThat(list.toString()).doesNotContain(rubricOf(run).toString());
  }

  /** Skills "ninguna": el desafío calibra sin las del curso. */
  @Test
  void aChallengeWithNoSkillsCalibratesWithoutTheCourseOnes() throws Exception {
    UUID course = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    UUID courseRun = calibrateCourse(course);
    assertThat(snapshotSkillsOf(courseRun)).isNotEmpty();
    CopilotSession session = seedSummary(course, challenge, true, SkillsMode.NONE);

    UUID draftId = handoffs.handoff(course, session.id(), session.revision(), ACTOR);
    UUID run = launchAndRun(course, json.createObjectNode().put("draft_id", draftId.toString()), OWN_DIMENSIONS);

    assertThat(stateOf(run)).isEqualTo("PASSED");
    assertThat(snapshotSkillsOf(run)).isEmpty();
    assertThat(activeRunOf(course)).isEqualTo(courseRun);
  }

  private enum SkillsMode { INHERIT, REPLACE, NONE }

  // Sesión de desafío en SUMMARY, lista para entregar, con tres casos confirmados. Con rúbrica propia lleva las dimensiones
  // razonamiento y casos_borde; si hereda, lleva las del curso (autonomia y claridad) como solo lectura.
  private CopilotSession seedSummary(UUID course, UUID challenge, boolean ownRubric, SkillsMode skills) {
    ownCourse(course);
    CURSOS_DEL_DOCENTE.add(course);
    ObjectNode bundle = json.createObjectNode().put("schema_version", 2).put("kind", "CHALLENGE")
        .put("challenge_id", challenge.toString());
    bundle.putObject("context").put("rubric_name", "Rúbrica del desafío " + challenge);
    bundle.set("dimensions", ownRubric ? ownDimensions() : dimensions("autonomia", "claridad"));
    ArrayNode bundleSkills = bundle.putArray("skills");
    if (skills == SkillsMode.REPLACE) {
      bundleSkills.addObject().put("name", "Skill del desafío")
          .put("markdown", "# Desafío\n\nPedí el razonamiento antes de la respuesta.");
    }
    bundle.set("golden_cases", ownRubric ? cases("razonamiento", "casos_borde") : cases("autonomia", "claridad"));
    List<CopilotDraftMeta.CaseStatus> statuses = new ArrayList<>();
    for (int i = 0; i < 3; i++) {
      statuses.add(new CopilotDraftMeta.CaseStatus(i, CopilotDraftMeta.ReviewStatus.CONFIRMED,
          CopilotDraftMeta.RehearsalState.SKIPPED, null));
    }
    var decision = skills == SkillsMode.INHERIT ? CopilotDraftMeta.SkillsDecision.INHERIT
        : skills == SkillsMode.REPLACE ? CopilotDraftMeta.SkillsDecision.USE : CopilotDraftMeta.SkillsDecision.SKIP;
    var meta = new CopilotDraftMeta(statuses, decision, true, ownRubric, List.of());
    Instant now = Instant.now();
    CopilotSession fresh = new CopilotSession(UUID.randomUUID(), TestOrganization.ID, course, challenge, TEACHER,
        CopilotStage.SUMMARY, bundle, CopilotDraftJson.toJson(meta, null, List.of()), 12, 3, now, now,
        CopilotPolicy.expiresAfter(now));
    return store.createOrGetActive(fresh).session();
  }

  /**
   * Marca cada caso entregado con su orden en la conversación y guarda su referencia: el proveedor local responde la
   * nota de ese caso. Se hace antes de lanzar la corrida, porque la corrida lee los casos del conjunto del borrador.
   */
  private void markCasesForProvider(UUID draftId) throws Exception {
    UUID goldenSet = jdbc.queryForObject("select resource_version_id from llm.calibration_draft_resources"
        + " where draft_id = ? and resource_kind = 'GOLDEN_SET'", UUID.class, draftId);
    List<Map<String, Object>> rows = jdbc.queryForList("select id, case_order, reference_scores::text as scores"
        + " from llm.golden_set_cases where golden_set_version_id = ? order by case_order", goldenSet);
    assertThat(rows).hasSize(6);
    Map<String, Map<String, Integer>> byMark = new java.util.HashMap<>();
    for (Map<String, Object> row : rows) {
      int order = ((Number) row.get("case_order")).intValue();
      String mark = "CASO-COP-" + order;
      Map<String, Integer> reference = new java.util.HashMap<>();
      json.readTree(row.get("scores").toString()).fields()
          .forEachRemaining(entry -> reference.put(entry.getKey(), entry.getValue().asInt()));
      byMark.put(mark, reference);
      ArrayNode transcript = json.createArrayNode()
          .add(json.createObjectNode().put("role", "STUDENT").put("content", "Caso " + mark + ": no sé por dónde empezar."))
          .add(json.createObjectNode().put("role", "TUTOR").put("content", "¿Qué datos de entrada tenés?"));
      jdbc.update("update llm.golden_set_cases set transcript = cast(? as jsonb) where id = ?",
          transcript.toString(), UUID.fromString(row.get("id").toString()));
    }
    referenceByMark = byMark;
  }

  /** Nota de la referencia del caso que nombra el pedido; si ninguna marca lo nombra, la nota por defecto. */
  @Override
  protected int scoreFor(String request, String key) {
    return referenceByMark.entrySet().stream().filter(entry -> request.contains(entry.getKey())).findFirst()
        .map(entry -> entry.getValue().getOrDefault(key, providerScore)).orElse(providerScore);
  }

  private void drain() {
    while (runner.runNext()) {
      // Corre lo encolado por este test.
    }
  }

  private static List<String> keysOf(JsonNode dimensions) {
    List<String> keys = new ArrayList<>();
    dimensions.forEach(dimension -> keys.add(dimension.path("key").asText()));
    return keys;
  }
}
