package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.EncryptedSecretService;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseCalibrationPermissionPort;
import ar.edu.utn.frc.tup.piv.llm.application.worker.CalibrationRunWorker;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Calibración propia de un desafío por la vía nueva (B3, KD1 y KD6) contra Postgres real y el proveedor local: la
 * corrida se liga al desafío, se activa sola para ese desafío y nunca reemplaza al curso; un desafío congelado no se
 * reemplaza; el bundle puede heredar la rúbrica y las skills del curso.
 */
class ChallengeOwnCalibrationIT extends AbstractIntegrationIT {
  private static final String COURSES = "/api/llm/courses/";
  private static final String BUNDLES = "calibration-bundles";
  private static final String COURSE_DIMENSIONS = "autonomia,claridad";
  private static final String OWN_DIMENSIONS = "razonamiento,casos_borde";

  @MockitoBean CourseCalibrationPermissionPort calibrationPermissions;
  @Autowired ProviderCredentialRepository models;
  @Autowired EncryptedSecretService encrypted;
  @Autowired CalibrationRunWorker worker;
  @Autowired CalibrationRunRepository runs;

  private HttpServer server;
  /** Claves de dimensión que el proveedor responde en la corrida que se despacha. */
  private volatile List<String> providerKeys = List.of();

  @BeforeEach
  void prepare() throws Exception {
    lenient().when(calibrationPermissions.permissionOf(any())).thenReturn(CalibrationPermission.ALLOWED);
    jdbc.update("update llm.model_deployments set evaluator_state='CANDIDATE', calibration_target=false"
        + " where evaluator_state='ACTIVE' or calibration_target");
    jdbc.update("delete from llm.gateway_budget_policies where function_key = 'EVALUATOR'");
    jdbc.update("insert into llm.gateway_budget_policies (organization_id, policy_id, function_key, period_kind,"
        + " max_calls, max_tokens, max_cost_usd, reason) values ('a0000000-0000-4000-8000-000000000001'::uuid, ?,"
        + " 'EVALUATOR', 'UTC_DAY', 100000, 100000000, 100000.0, 'Challenge own calibration IT')", UUID.randomUUID());
    while (true) {
      var claimed = runs.claimNextQueued();
      if (claimed.isEmpty()) {
        break;
      }
      runs.fail(claimed.orElseThrow().id(), "TEST_DRAINED", "Fila residual de otro IT");
    }
    startProvider();
  }

  @AfterEach
  void stop() {
    if (server != null) {
      server.stop(0);
    }
  }

  // ---------------------------------------------------------------- el problema (punto 0)

  /** Antes del cambio, aprobar una corrida de desafío por B3 la dejaba como calibración activa del curso. */
  @Test
  void anOwnChallengeCalibrationNeverReplacesTheCourseOne() throws Exception {
    UUID course = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    var courseRun = calibrateCourse(course);
    long baselinesBefore = count("select count(*) from llm.calibration_course_baselines where course_id = ?", course);

    var created = create(course, challengeBundle(challenge, ownDimensions(), null));
    UUID run = launchAndRun(course, created, OWN_DIMENSIONS);

    assertThat(stateOf(run)).isEqualTo("PASSED");
    assertThat(activeRunOf(course)).as("el curso conserva su calibración").isEqualTo(courseRun);
    assertThat(count("select count(*) from llm.calibration_course_baselines where course_id = ?", course))
        .as("el curso conserva su baseline").isEqualTo(baselinesBefore);
    assertThat(jdbc.queryForObject("select effective_scope from llm.calibration_runs where id = ?", String.class,
        run)).isEqualTo("CHALLENGE");
    assertThat(count("select count(*) from llm.challenge_subcalibration_runs where calibration_run_id = ?"
        + " and challenge_id = ? and draft_id = ? and overlay_id is null and active_slot", run, challenge,
        UUID.fromString(created.path("draft_id").asText()))).isEqualTo(1);
    assertThat(jdbc.queryForObject("select calibration_run_id from llm.challenge_calibration_assignments"
        + " where challenge_id = ?", UUID.class, challenge)).as("rige el desafío").isEqualTo(run);
  }

  // ---------------------------------------------------------------- herencia de rúbrica y skills (KD6)

  /** Un desafío que hereda la rúbrica, con casos propios: no crea pack, usa la rúbrica y las skills del curso. */
  @Test
  void aChallengeThatInheritsTheRubricAndSkillsIsCalibratedAndGovernsOnlyTheChallenge() throws Exception {
    UUID course = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    UUID courseRun = calibrateCourse(course);
    UUID courseRubric = rubricOf(courseRun);
    List<UUID> courseSkills = snapshotSkillsOf(courseRun);
    assertThat(courseSkills).as("el curso calibró con una skill").hasSize(1);
    long families = count("select count(*) from llm.rubric_families where course_id = ?", course);

    var created = create(course, challengeBundle(challenge, null, null));

    assertThat(created.path("rubric_version_id").asText()).isEqualTo(courseRubric.toString());
    assertThat(created.path("skill_version_ids")).extracting(JsonNode::asText)
        .containsExactlyElementsOf(courseSkills.stream().map(UUID::toString).toList());
    assertThat(count("select count(*) from llm.rubric_families where course_id = ?", course))
        .as("heredar no crea un pack").isEqualTo(families);
    UUID run = launchAndRun(course, created, COURSE_DIMENSIONS);

    assertThat(stateOf(run)).isEqualTo("PASSED");
    assertThat(rubricOf(run)).isEqualTo(courseRubric);
    assertThat(activeRunOf(course)).isEqualTo(courseRun);
    assertThat(assignedRun(challenge)).isEqualTo(run);
    assertThat(snapshotSkillsOf(run)).containsExactlyElementsOf(courseSkills);
  }

  /** Un desafío con rúbrica propia recorre el mismo camino y el curso queda igual. */
  @Test
  void aChallengeWithItsOwnRubricGovernsOnlyTheChallengeAndKeepsTheCourseList() throws Exception {
    UUID course = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    UUID courseRun = calibrateCourse(course);
    UUID courseRubric = rubricOf(courseRun);

    var created = create(course, challengeBundle(challenge, ownDimensions(), null));
    UUID run = launchAndRun(course, created, OWN_DIMENSIONS);

    assertThat(created.path("rubric_version_id").asText()).isNotEqualTo(courseRubric.toString());
    assertThat(stateOf(run)).isEqualTo("PASSED");
    assertThat(activeRunOf(course)).isEqualTo(courseRun);
    assertThat(assignedRun(challenge)).isEqualTo(run);
    assertThat(rubricOf(run)).isEqualTo(UUID.fromString(created.path("rubric_version_id").asText()));
    // La lista de rúbricas del curso (la que ve el docente) no incluye la del desafío.
    var list = body(mvc.perform(asHumanTeacher(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
        .get(COURSES + course + "/rubric-packs"), course)).andExpect(status().isOk()));
    assertThat(list.toString()).doesNotContain(created.path("rubric_version_id").asText());
  }

  /** {@code skills} ausente hereda, {@code []} deja ninguna y una lista reemplaza. */
  @Test
  void challengeSkillsAreInheritedWhenAbsentEmptyWhenListIsEmptyAndReplacedWhenListed() throws Exception {
    UUID course = UUID.randomUUID();
    UUID courseRun = calibrateCourse(course);
    List<UUID> courseSkills = snapshotSkillsOf(courseRun);

    var inherited = create(course, challengeBundle(UUID.randomUUID(), null, null));
    var none = create(course, challengeBundle(UUID.randomUUID(), null, json.createArrayNode()));
    var replaced = create(course, challengeBundle(UUID.randomUUID(), null,
        json.createArrayNode().add(json.createObjectNode().put("name", "Skill del desafío")
            .put("markdown", "# Desafío\n\nPedí el razonamiento antes de la respuesta."))));

    assertThat(inherited.path("skill_version_ids")).hasSize(courseSkills.size());
    assertThat(none.path("skill_version_ids")).isEmpty();
    assertThat(replaced.path("skill_version_ids")).hasSize(1);
    assertThat(replaced.path("skill_version_ids").get(0).asText()).isNotEqualTo(courseSkills.get(0).toString());
  }

  /** Para un bundle de curso, {@code skills} ausente sigue sin skills. */
  @Test
  void aCourseBundleWithoutSkillsKeepsHavingNone() throws Exception {
    UUID course = UUID.randomUUID();
    ObjectNode bundle = courseBundle("Curso sin skills");
    bundle.remove("skills");

    var created = create(course, bundle);

    assertThat(created.path("skill_version_ids")).isEmpty();
  }

  /** Un curso sin calibración activa no tiene rúbrica que heredar: 422 con la ruta y sin efectos. */
  @Test
  void inheritingWithoutAnActiveCourseCalibrationIs422AtDimensionsAndCreatesNothing() throws Exception {
    UUID course = UUID.randomUUID();

    var rejected = body(createRaw(course, UUID.randomUUID(), challengeBundle(UUID.randomUUID(), null, null))
        .andExpect(status().isUnprocessableEntity()));

    assertThat(rejected.toString()).contains("CHALLENGE_RUBRIC_NOT_INHERITABLE").contains("dimensions");
    assertThat(count("select count(*) from llm.calibration_drafts where course_id = ?", course)).isZero();
    assertThat(count("select count(*) from llm.rubric_families where course_id = ?", course)).isZero();
    assertThat(count("select count(*) from llm.golden_set_families where course_id = ?", course)).isZero();
  }

  /** :validate responde lo mismo que la creación: la herencia vale con CHALLENGE y un curso calibrado. */
  @Test
  void validateAnswersLikeTheCreationForInheritedDimensions() throws Exception {
    UUID course = UUID.randomUUID();
    ObjectNode inheriting = challengeBundle(UUID.randomUUID(), null, null);
    var withoutCalibration = validate(course, inheriting);
    calibrateCourse(course);
    var calibrated = validate(course, inheriting);
    ObjectNode wrongKeys = challengeBundle(UUID.randomUUID(), null, null);
    wrongKeys.set("golden_cases", cases("otra_clave", "claridad"));
    var mismatch = validate(course, wrongKeys);
    ObjectNode courseWithout = courseBundle("Sin dimensiones");
    courseWithout.remove("dimensions");
    var forCourse = validate(course, courseWithout);

    assertThat(withoutCalibration.path("valid").asBoolean()).isFalse();
    assertThat(withoutCalibration.path("errors").toString()).contains("\"/dimensions\"")
        .contains("no tiene una calibración activa");
    assertThat(calibrated.path("valid").asBoolean()).isTrue();
    assertThat(mismatch.path("valid").asBoolean()).isFalse();
    assertThat(mismatch.path("errors").toString()).contains("/golden_cases/0/reference_scores");
    assertThat(forCourse.path("valid").asBoolean()).isFalse();
    assertThat(forCourse.path("errors").toString()).contains("\"/dimensions\"");
  }

  private JsonNode validate(UUID course, ObjectNode bundle) throws Exception {
    return body(mvc.perform(asHumanTeacher(post(path(course, BUNDLES + ":validate")), course)
        .content(bundle.toString())).andExpect(status().isOk()));
  }

  // ---------------------------------------------------------------- congelado (D-11)

  /** Un desafío congelado no se reemplaza: la corrida queda registrada y aprobada, pero la asignación no cambia. */
  @Test
  void aFrozenChallengeIsNotReplacedByAnApprovedRun() throws Exception {
    UUID course = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    UUID courseRun = calibrateCourse(course);
    UUID first = launchAndRun(course, create(course, challengeBundle(challenge, ownDimensions(), null)),
        OWN_DIMENSIONS);
    assertThat(assignedRun(challenge)).isEqualTo(first);
    jdbc.update("update llm.challenge_calibration_assignments set first_attempt_id = ?, locked_at = now()"
        + " where challenge_id = ?", UUID.randomUUID(), challenge);

    ObjectNode next = challengeBundle(challenge, ownDimensions(), null);
    ((ObjectNode) next.get("context")).put("rubric_name", "Otra rúbrica " + UUID.randomUUID());
    var created = create(course, next);
    UUID second = launchAndRun(course, created, OWN_DIMENSIONS);

    assertThat(stateOf(second)).isEqualTo("PASSED");
    assertThat(assignedRun(challenge)).as("sigue con la de los primeros intentos").isEqualTo(first);
    assertThat(activeRunOf(course)).isEqualTo(courseRun);
    assertThat(count("select count(*) from llm.challenge_subcalibration_runs where calibration_run_id = ?"
        + " and not active_slot", second)).as("queda registrada, sin regir").isEqualTo(1);
    assertThat(count("select count(*) from llm.audit_events where action = 'calibration.challenge-activation-skipped'"
        + " and resource_id = ?", second)).as("el seguimiento lo dice").isEqualTo(1);
  }

  /** La activación manual de una corrida de desafío no la deja como calibración del curso. */
  @Test
  void aChallengeRunCannotBeActivatedByHandAsTheCourseCalibration() throws Exception {
    UUID course = UUID.randomUUID();
    UUID courseRun = calibrateCourse(course);
    UUID run = launchAndRun(course, create(course, challengeBundle(UUID.randomUUID(), ownDimensions(), null)),
        OWN_DIMENSIONS);

    var rejected = body(mvc.perform(asHumanTeacher(post(path(course, "calibrations/" + run + "/activate")), course)
        .content("{\"preview_token\":\"x\",\"challenge_ids\":[]}"))
        .andExpect(status().isConflict()));

    assertThat(rejected.toString()).contains("CALIBRATION_RUN_IS_CHALLENGE");
    assertThat(activeRunOf(course)).isEqualTo(courseRun);
  }

  /** El borrador vuelve con su desafío y la misma clave devuelve lo creado, también con la herencia. */
  @Test
  void theCreatedAnswerCarriesTheChallengeAndTheReplayReturnsTheSameDraft() throws Exception {
    UUID course = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    calibrateCourse(course);
    UUID key = UUID.randomUUID();
    ObjectNode bundle = challengeBundle(challenge, null, null);

    var first = body(createRaw(course, key, bundle).andExpect(status().isCreated()));
    var replay = body(createRaw(course, key, bundle).andExpect(status().isCreated()));

    assertThat(first.path("challenge_id").asText()).isEqualTo(challenge.toString());
    assertThat(replay.path("draft_id").asText()).isEqualTo(first.path("draft_id").asText());
    assertThat(replay.path("challenge_id").asText()).isEqualTo(challenge.toString());
    assertThat(replay.path("skill_version_ids")).isEqualTo(first.path("skill_version_ids"));
    var course1 = body(createRaw(course, UUID.randomUUID(), courseBundle("Otra del curso " + UUID.randomUUID()))
        .andExpect(status().isCreated()));
    assertThat(course1.has("challenge_id")).isFalse();
  }

  // ---------------------------------------------------------------- ayudas

  private String path(UUID course, String tail) {
    return COURSES + course + "/" + tail;
  }

  private long count(String sql, Object... args) {
    Long total = jdbc.queryForObject(sql, Long.class, args);
    return total == null ? 0 : total;
  }

  private String stateOf(UUID run) {
    return jdbc.queryForObject("select state from llm.calibration_runs where id = ?", String.class, run);
  }

  private UUID rubricOf(UUID run) {
    return jdbc.queryForObject("select rubric_version_id from llm.calibration_runs where id = ?", UUID.class, run);
  }

  private UUID activeRunOf(UUID course) {
    return jdbc.queryForObject("select calibration_run_id from llm.active_calibrations where course_id = ?",
        UUID.class, course);
  }

  private UUID assignedRun(UUID challenge) {
    return jdbc.queryForObject("select calibration_run_id from llm.challenge_calibration_assignments"
        + " where challenge_id = ?", UUID.class, challenge);
  }

  private List<UUID> snapshotSkillsOf(UUID run) {
    return jdbc.queryForList("select skill_version_id from llm.calibration_skill_snapshots"
        + " where calibration_run_id = ? order by execution_order, snapshot_id", UUID.class, run);
  }

  private JsonNode create(UUID course, ObjectNode bundle) throws Exception {
    return body(createRaw(course, UUID.randomUUID(), bundle).andExpect(status().isCreated()));
  }

  private org.springframework.test.web.servlet.ResultActions createRaw(UUID course, UUID key, ObjectNode bundle)
      throws Exception {
    return mvc.perform(asHumanTeacher(post(path(course, BUNDLES)), course)
        .header("Idempotency-Key", key.toString()).header("X-Request-Id", "req-" + key)
        .content(bundle.toString()));
  }

  /** Lanza la corrida del borrador creado, la ejecuta con el proveedor local y devuelve su id. */
  private UUID launchAndRun(UUID course, JsonNode created, String keys) throws Exception {
    providerKeys = List.of(keys.split(","));
    UUID draft = UUID.fromString(created.path("draft_id").asText());
    var run = body(mvc.perform(asHumanTeacher(post(path(course, "calibration-drafts/" + draft + "/runs")), course)
        .header("Idempotency-Key", UUID.randomUUID().toString()).header("X-Request-Id", "req-run"))
        .andExpect(result -> assertThat(result.getResponse().getStatus())
            .as(result.getResponse().getContentAsString()).isEqualTo(202)));
    worker.dispatch();
    return UUID.fromString(run.path("id").asText());
  }

  /** Calibra un curso por B3 hasta dejarle una calibración activa con una skill propia. */
  private UUID calibrateCourse(UUID course) throws Exception {
    var created = create(course, courseBundle("Rúbrica del curso " + course));
    UUID run = launchAndRun(course, created, COURSE_DIMENSIONS);
    assertThat(stateOf(run)).isEqualTo("PASSED");
    assertThat(activeRunOf(course)).isEqualTo(run);
    return run;
  }

  private ObjectNode levels() {
    ObjectNode levels = json.createObjectNode();
    levels.set("low", anchor("Sin intentos propios.", 25));
    levels.set("medium", anchor("Intenta con ayuda.", 60));
    levels.set("high", anchor("Resuelve solo y explica.", 90));
    return levels;
  }

  private ObjectNode anchor(String behavior, int score) {
    return json.createObjectNode().put("behavior", behavior).put("example", behavior + " Ejemplo.")
        .put("reference_score", score);
  }

  private ArrayNode dimensions(String... keys) {
    ArrayNode dimensions = json.createArrayNode();
    for (String key : keys) {
      dimensions.add(json.createObjectNode().put("key", key).put("name", key).put("weight", 50)
          .put("description", "Evalúa " + key).set("levels", levels()));
    }
    return dimensions;
  }

  private ArrayNode ownDimensions() {
    return dimensions("razonamiento", "casos_borde");
  }

  private ArrayNode cases(String... keys) {
    ArrayNode cases = json.createArrayNode();
    for (int i = 0; i < 3; i++) {
      ObjectNode scores = json.createObjectNode();
      for (String key : keys) {
        scores.put(key, 80);
      }
      ArrayNode transcript = json.createArrayNode()
          .add(json.createObjectNode().put("role", "STUDENT").put("content", "Pregunta " + i))
          .add(json.createObjectNode().put("role", "TUTOR").put("content", "Pensemos juntos " + i));
      cases.add(json.createObjectNode().put("level_hint", "MEDIUM").set("transcript", transcript));
      ((ObjectNode) cases.get(i)).set("reference_scores", scores);
    }
    return cases;
  }

  private ObjectNode courseBundle(String name) {
    ObjectNode root = json.createObjectNode().put("schema_version", 2).put("kind", "COURSE");
    root.set("context", json.createObjectNode().put("rubric_name", name));
    root.set("skills", json.createArrayNode().add(json.createObjectNode().put("name", "Tono del curso")
        .put("markdown", "# Tono\n\nRespondé con preguntas guía.")));
    root.set("dimensions", dimensions("autonomia", "claridad"));
    root.set("golden_cases", cases("autonomia", "claridad"));
    return root;
  }

  /** Bundle de desafío; {@code dimensions} nulo hereda y {@code skills} nulo (ausente) hereda. */
  private ObjectNode challengeBundle(UUID challenge, ArrayNode dimensions, ArrayNode skills) {
    ObjectNode root = json.createObjectNode().put("schema_version", 2).put("kind", "CHALLENGE")
        .put("challenge_id", challenge.toString());
    root.set("context", json.createObjectNode().put("rubric_name", "Rúbrica del desafío " + challenge));
    if (skills != null) {
      root.set("skills", skills);
    }
    if (dimensions != null) {
      root.set("dimensions", dimensions);
    }
    root.set("golden_cases", dimensions == null ? cases("autonomia", "claridad") : cases("razonamiento", "casos_borde"));
    return root;
  }

  /** Proveedor OpenAI-compatible local: responde la nota 80 en cada clave de {@link #providerKeys}. */
  private void startProvider() throws Exception {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/v1/chat/completions", ex -> {
      String request = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
      var match = Pattern.compile("profileHash.*?([a-f0-9]{64})").matcher(request);
      String hash = match.find() ? match.group(1) : "invalid-profile-hash";
      StringBuilder scores = new StringBuilder();
      for (String key : providerKeys) {
        if (scores.length() > 0) {
          scores.append(',');
        }
        scores.append("{\\\"unitId\\\":\\\"").append(key).append("\\\",\\\"score\\\":80}");
      }
      String content = "{\\\"schemaVersion\\\":\\\"1.0\\\",\\\"profileHash\\\":\\\"" + hash + "\\\",\\\"scores\\\":["
          + scores + "]}";
      byte[] payload = ("{\"choices\":[{\"message\":{\"content\":\"" + content
          + "\"}}],\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":5}}").getBytes(StandardCharsets.UTF_8);
      ex.sendResponseHeaders(200, payload.length);
      ex.getResponseBody().write(payload);
      ex.close();
    });
    server.start();
    var credential = models.create(new ProviderCredentialRepository.NewCredential("openai-compatible",
        "local-" + UUID.randomUUID(), java.util.Map.of("baseUrl", "http://127.0.0.1:" + server.getAddress().getPort()
            + "/v1"), encrypted.encrypt("{\"apiKey\":\"sk-local-1234567\"}"), "sk-4567"), TEACHER);
    var deployment = models.createCandidate(credential.id(), descriptorDeModelo("modelo-local"), 3);
    models.markChatVerified(deployment.id());
    models.activate(deployment.id());
    // La corrida desde un borrador exige las capacidades certificadas del modelo.
    jdbc.update("update llm.model_deployments set capabilities = cast(? as jsonb) where id = ?",
        "{\"kind\":\"chat\",\"context_window_tokens\":131072,\"tokenizer_id\":\"utf8-codepoint/4\","
            + "\"snapshot_version\":\"deployment-capabilities/1\",\"signature\":\"sha256:" + "0".repeat(64)
            + "\",\"observed_at\":\"2026-10-22T05:30:00Z\"}", deployment.id());
  }

  private static ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor descriptorDeModelo(String modelId) {
    return new ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor(modelId, modelId, null,
        new ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCapabilities(true, true, true, true, true, true, false,
            false, false), java.util.Map.of());
  }
}
