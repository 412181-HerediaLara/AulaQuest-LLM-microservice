package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseCalibrationPermissionPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseGoldenSetService;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.BundleFixtures;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.io.InputStream;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * Bundle del docente contra Postgres real: validar sin guardar, crear el borrador completo (curso y desafío),
 * replay por clave, 422 sin filas, rollback total si falla un caso del golden set, permisos, y la corrida
 * lanzada desde el borrador creado.
 */
class CalibrationBundleDraftIT extends AbstractIntegrationIT {
  private static final String BUNDLES = "/api/llm/courses/";

  @MockitoBean CourseCalibrationPermissionPort calibrationPermissions;
  @MockitoSpyBean CourseGoldenSetService goldenSetsSpy;

  /** El permiso de calibración se resuelve como ALLOWED: el curso no está levantado en el IT. */
  @BeforeEach
  void allowCalibration() {
    lenient().when(calibrationPermissions.permissionOf(any())).thenReturn(CalibrationPermission.ALLOWED);
  }

  private static String path(UUID course, String tail) {
    return BUNDLES + course + "/" + tail;
  }

  /** Bundle v2 del curso con la skill de catálogo quitada: solo skill en línea, para no depender del catálogo. */
  private JsonNode courseV2(String name) throws IOException {
    ObjectNode root = (ObjectNode) json.readTree(resource("/bundle/rubric-bundle-v2-course.json"));
    withLevels(root);
    root.set("skills", json.createArrayNode().add(json.createObjectNode()
        .put("name", name).put("markdown", "# Tono\n\nRespondé con preguntas guía.")));
    ObjectNode context = (ObjectNode) root.get("context");
    context.put("rubric_name", name);
    return root;
  }

  private JsonNode challengeV2() throws IOException {
    ObjectNode root = (ObjectNode) json.readTree(resource("/bundle/rubric-bundle-v2-challenge.json"));
    // El fixture de desafío no trae niveles: se toman los del curso (crear la rúbrica exige sus anclas).
    JsonNode levels = ((ObjectNode) json.readTree(resource("/bundle/rubric-bundle-v2-course.json"))
        .get("dimensions").get(0)).get("levels");
    ((com.fasterxml.jackson.databind.node.ArrayNode) root.get("dimensions")).forEach(d -> ((ObjectNode) d).set("levels", levels));
    root.set("skills", json.createArrayNode().add(json.createObjectNode()
        .put("name", "Guía del desafío").put("markdown", "# Guía\n\nPedí el razonamiento antes de la respuesta.")));
    return root;
  }

  /** Copia los niveles de la primera dimensión a las que no los traen: crear la rúbrica exige sus anclas. */
  private void withLevels(ObjectNode root) {
    var dimensions = (com.fasterxml.jackson.databind.node.ArrayNode) root.get("dimensions");
    JsonNode levels = dimensions.get(0).get("levels");
    dimensions.forEach(d -> {
      if (!d.has("levels")) {
        ((ObjectNode) d).set("levels", levels);
      }
    });
  }

  /** Las tres anclas son obligatorias: sin niveles, :validate responde error con la ruta y la carga es 422 sin efectos. */
  @Test
  void aDimensionWithoutLevelsIsAnErrorAtItsPathAndTheLoadCreatesNothing() throws Exception {
    UUID course = UUID.randomUUID();
    ObjectNode root = (ObjectNode) json.readTree(resource("/bundle/rubric-bundle-v2-course.json"));
    ((ObjectNode) ((com.fasterxml.jackson.databind.node.ArrayNode) root.get("dimensions")).get(1)).remove("levels");
    root.set("skills", json.createArrayNode().add(json.createObjectNode()
        .put("name", "Tono").put("markdown", "# Tono\n\nPreguntas guía.")));

    var validation = body(mvc.perform(asHumanTeacher(post(path(course, "calibration-bundles:validate")), course)
        .content(root.toString())).andExpect(status().isOk()));
    assertThat(validation.path("valid").asBoolean()).isFalse();
    assertThat(validation.path("errors").toString()).contains("\"/dimensions/1/levels\"")
        .contains("necesita los tres niveles (bajo, medio y alto), cada uno con conducta y ejemplo");

    var rejected = body(create(course, UUID.randomUUID(), root).andExpect(status().isUnprocessableEntity()));
    assertThat(rejected.toString()).contains("RUBRIC_BUNDLE_INVALID");
    assertThat(count("select count(*) from llm.rubric_families where course_id = ?", course)).isZero();
    assertThat(count("select count(*) from llm.calibration_drafts where course_id = ?", course)).isZero();
  }

  /** Un nivel con conducta y sin ejemplo: :validate lo marca con su ruta exacta. */
  @Test
  void aLevelWithoutExampleIsAnErrorAtItsPath() throws Exception {
    UUID course = UUID.randomUUID();
    ObjectNode root = (ObjectNode) json.readTree(resource("/bundle/rubric-bundle-v2-course.json"));
    ((ObjectNode) ((com.fasterxml.jackson.databind.node.ArrayNode) root.get("dimensions")).get(0)
        .get("levels").get("medium")).remove("example");

    var validation = body(mvc.perform(asHumanTeacher(post(path(course, "calibration-bundles:validate")), course)
        .content(root.toString())).andExpect(status().isOk()));
    assertThat(validation.path("valid").asBoolean()).isFalse();
    assertThat(validation.path("errors").toString()).contains("\"/dimensions/0/levels/medium/example\"");
  }

  /** Un nivel sin nota de referencia: el bundle es válido, con un aviso en la ruta y la nota por defecto. */
  @Test
  void aLevelWithoutReferenceScoreWarnsAndKeepsTheDraftCreatable() throws Exception {
    UUID course = UUID.randomUUID();
    ObjectNode root = (ObjectNode) json.readTree(resource("/bundle/rubric-bundle-v2-course.json"));
    ((ObjectNode) ((com.fasterxml.jackson.databind.node.ArrayNode) root.get("dimensions")).get(0)
        .get("levels").get("low")).remove("reference_score");
    root.set("skills", json.createArrayNode().add(json.createObjectNode()
        .put("name", "Tono").put("markdown", "# Tono\n\nPreguntas guía.")));

    var validation = body(mvc.perform(asHumanTeacher(post(path(course, "calibration-bundles:validate")), course)
        .content(root.toString())).andExpect(status().isOk()));
    assertThat(validation.path("valid").asBoolean()).isTrue();
    assertThat(validation.path("warnings").toString()).contains("\"/dimensions/0/levels/low/reference_score\"");

    var created = body(create(course, UUID.randomUUID(), root).andExpect(status().isCreated()));
    assertThat(count("select count(*) from llm.calibration_drafts where draft_id = ?",
        UUID.fromString(created.path("draft_id").asText()))).isEqualTo(1);
  }

  private InputStream resource(String name) {
    return CalibrationBundleDraftIT.class.getResourceAsStream(name);
  }

  private org.springframework.test.web.servlet.ResultActions create(UUID course, UUID key, Object body)
      throws Exception {
    return mvc.perform(asHumanTeacher(post(path(course, "calibration-bundles")), course)
        .header("Idempotency-Key", key.toString()).header("X-Request-Id", "req-" + key)
        .content(json.writeValueAsString(body)));
  }

  private int count(String sql, Object... args) {
    Integer total = jdbc.queryForObject(sql, Integer.class, args);
    return total == null ? 0 : total;
  }

  @Test
  void validateAnswers200WithPathsAndDoesNotSaveAnything() throws Exception {
    UUID course = UUID.randomUUID();
    ObjectNode broken = BundleFixtures.bundle(3);
    broken.put("schema_version", 9);

    var body = body(mvc.perform(asHumanTeacher(post(path(course, "calibration-bundles:validate")), course)
        .content(broken.toString())).andExpect(status().isOk()));

    assertThat(body.path("valid").asBoolean()).isFalse();
    assertThat(body.path("errors").get(0).path("path").asText()).isEqualTo("/schema_version");
    assertThat(count("select count(*) from llm.rubric_families where course_id = ?", course)).isZero();
  }

  @Test
  void validateAcceptsAValidV1BundleAndRejectsNonJsonWith400() throws Exception {
    UUID course = UUID.randomUUID();
    var body = body(mvc.perform(asHumanTeacher(post(path(course, "calibration-bundles:validate")), course)
        .content(BundleFixtures.bundle(3).toString())).andExpect(status().isOk()));
    assertThat(body.path("valid").asBoolean()).isTrue();

    mvc.perform(asHumanTeacher(post(path(course, "calibration-bundles:validate")), course)
        .content("esto no es json {")).andExpect(status().isBadRequest());
  }

  @Test
  void aValidCourseBundleCreatesEveryDraftPieceAndCanLaunchARun() throws Exception {
    UUID course = UUID.randomUUID();
    UUID key = UUID.randomUUID();
    seedCertifiedCalibrationTarget();

    var created = body(create(course, key, courseV2("Rúbrica del curso uno")).andExpect(status().isCreated())
        .andExpect(header().string("Location", org.hamcrest.Matchers.containsString("/calibration-drafts/"))));
    UUID draft = UUID.fromString(created.path("draft_id").asText());
    UUID rubric = UUID.fromString(created.path("rubric_version_id").asText());
    UUID golden = UUID.fromString(created.path("golden_set_version_id").asText());

    assertThat(created.path("skill_version_ids")).hasSize(1);
    assertThat(count("select count(*) from llm.calibration_drafts where draft_id = ? and target_type = 'COURSE'"
        + " and creation_idempotency_key = ?", draft, key)).isEqualTo(1);
    assertThat(count("select count(*) from llm.calibration_draft_skills where draft_id = ?", draft)).isEqualTo(1);
    assertThat(count("select count(*) from llm.golden_set_cases where golden_set_version_id = ?"
        + " and score_sources->>'autonomia' = 'TEACHER'", golden)).isPositive();
    assertThat(count("select count(*) from llm.golden_set_versions where id = ? and state = 'DRAFT'", golden))
        .isEqualTo(1);
    assertThat(count("select count(*) from llm.rubric_version_v2 where id = ?", rubric)).isEqualTo(1);

    // Lanzar desde el borrador publica su rúbrica y su golden set en la misma transacción y encola la corrida.
    var run = body(mvc.perform(asHumanTeacher(post(path(course, "calibration-drafts/" + draft + "/runs")), course)
        .header("Idempotency-Key", UUID.randomUUID().toString()).header("X-Request-Id", "req-run"))
        .andExpect(result -> assertThat(result.getResponse().getStatus())
            .as(result.getResponse().getContentAsString()).isEqualTo(202)));
    assertThat(run.path("state").asText()).isNotBlank();
    assertThat(run.path("rubric_version_id").asText()).isEqualTo(rubric.toString());
    assertThat(run.path("draft_id").asText()).as("la respuesta de lanzar trae el borrador").isEqualTo(draft.toString());
    var read = body(mvc.perform(asHumanTeacher(
        get(path(course, "calibrations/" + run.path("id").asText())), course)).andExpect(status().isOk()));
    assertThat(read.path("draft_id").asText()).as("la lectura de la corrida trae su borrador")
        .isEqualTo(draft.toString());
    assertThat(read.has("parent_run_id")).as("una corrida del borrador no deriva de otra").isFalse();
    assertThat(count("select count(*) from llm.golden_set_versions where id = ? and state = 'PUBLISHED'", golden))
        .isEqualTo(1);
    assertThat(count("select count(*) from llm.rubric_version_v2 where id = ? and state = 'PUBLISHED'", rubric))
        .isEqualTo(1);
  }

  /** La revisión por tarjetas lee la procedencia de cada nota: lo cargado por bundle vuelve en el detalle. */
  @Test
  void theGoldenSetDetailReturnsTheScoreSourcesLoadedByTheBundle() throws Exception {
    UUID course = UUID.randomUUID();
    ObjectNode root = (ObjectNode) courseV2("Rúbrica con procedencia");
    var cases = (com.fasterxml.jackson.databind.node.ArrayNode) root.get("golden_cases");
    assertThat(cases).as("el fixture trae casos con score_source").isNotNull();

    var created = body(create(course, UUID.randomUUID(), root).andExpect(status().isCreated()));
    UUID golden = UUID.fromString(created.path("golden_set_version_id").asText());

    var detail = body(mvc.perform(asHumanTeacher(get(path(course, "golden-sets/" + golden)), course))
        .andExpect(status().isOk()));
    assertThat(detail.path("cases")).isNotEmpty();
    assertThat(detail.path("cases")).hasSameSizeAs(cases);
    for (int i = 0; i < cases.size(); i++) {
      JsonNode item = detail.path("cases").get(i);
      assertThat(item.path("score_sources")).as("caso " + i).isEqualTo(cases.get(i).get("score_source"));
    }
    assertThat(detail.path("cases").findValuesAsText("rehearsal_scores"))
        .as("el ensayo no se persiste junto al caso").isEmpty();
  }

  /** F1 del smoke: la revisión lee la rúbrica del borrador y ve sus dimensiones, con niveles, igual que el pack. */
  @Test
  void theRubricDetailOfABundleDraftReturnsItsDimensionsWithLevels() throws Exception {
    UUID course = UUID.randomUUID();
    ObjectNode root = (ObjectNode) courseV2("Rúbrica con dimensiones");
    var created = body(create(course, UUID.randomUUID(), root).andExpect(status().isCreated()));
    UUID rubric = UUID.fromString(created.path("rubric_version_id").asText());
    UUID golden = UUID.fromString(created.path("golden_set_version_id").asText());

    var detail = body(mvc.perform(asHumanTeacher(get(path(course, "rubrics/" + rubric)), course))
        .andExpect(status().isOk()));
    var pack = body(mvc.perform(asHumanTeacher(get(path(course, "rubric-packs/" + rubric)), course))
        .andExpect(status().isOk()));

    var bundleKeys = new java.util.ArrayList<String>();
    root.get("dimensions").forEach(d -> bundleKeys.add(d.get("key").asText()));
    assertThat(detail.path("state").asText()).isEqualTo("DRAFT");
    assertThat(detail.path("dimensions")).as("la revisión ve las dimensiones del bundle").hasSameSizeAs(bundleKeys);
    assertThat(detail.path("dimensions").findValuesAsText("key")).containsExactlyInAnyOrderElementsOf(bundleKeys);
    assertThat(detail.path("dimensions")).isEqualTo(pack.path("dimensions"));
    for (JsonNode dimension : detail.path("dimensions")) {
      for (String level : new String[] {"low", "medium", "high"}) {
        assertThat(dimension.path("anchors").path(level).path("behavior").asText()).isNotBlank();
        assertThat(dimension.path("anchors").path(level).path("example").asText()).isNotBlank();
        assertThat(dimension.path("anchors").path(level).path("reference_score").isNumber()).isTrue();
      }
    }
    var listed = body(mvc.perform(asHumanTeacher(get(path(course, "rubrics")), course)).andExpect(status().isOk()));
    assertThat(listed.path("items").findValuesAsText("id")).contains(rubric.toString());
    assertThat(listed.path("items").get(0).path("dimensions")).hasSameSizeAs(bundleKeys);

    // Referencia y procedencia por caso: lo que la tarjeta muestra junto a cada dimensión del bundle.
    var cases = body(mvc.perform(asHumanTeacher(get(path(course, "golden-sets/" + golden)), course))
        .andExpect(status().isOk())).path("cases");
    assertThat(cases).isNotEmpty();
    for (JsonNode item : cases) {
      assertThat(item.path("reference_scores").fieldNames()).toIterable().containsAll(bundleKeys);
      assertThat(item.path("score_sources").fieldNames()).toIterable().containsAll(bundleKeys);
    }
  }

  /** F1 del smoke: publicar la rúbrica del borrador la ve (antes 409 LLM_RESOURCE_NOT_DRAFT) y no la deja
   * publicar si el Golden Set preparado no trae la referencia de cada dimensión. */
  @Test
  void aBundleDraftRubricCanBePublishedThroughTheRubricRoute() throws Exception {
    UUID course = UUID.randomUUID();
    var created = body(create(course, UUID.randomUUID(), courseV2("Rúbrica a publicar"))
        .andExpect(status().isCreated()));
    UUID rubric = UUID.fromString(created.path("rubric_version_id").asText());

    mvc.perform(asHumanTeacher(post(path(course, "rubrics/" + rubric + "/publish")), course)
        .header("Idempotency-Key", UUID.randomUUID().toString()).header("X-Request-Id", "req-pub"))
        .andExpect(status().isOk());
    assertThat(count("select count(*) from llm.rubric_version_v2 where id = ? and state = 'PUBLISHED'", rubric))
        .isEqualTo(1);
    // Ya publicada, no es un borrador: sigue siendo el 409 de siempre.
    mvc.perform(asHumanTeacher(post(path(course, "rubrics/" + rubric + "/publish")), course)
        .header("Idempotency-Key", UUID.randomUUID().toString()).header("X-Request-Id", "req-pub2"))
        .andExpect(status().isConflict());
  }

  @Test
  void aBundleDraftRubricWithoutReferencesInItsGoldenSetIsNotPublished() throws Exception {
    UUID course = UUID.randomUUID();
    var created = body(create(course, UUID.randomUUID(), courseV2("Rúbrica sin referencias"))
        .andExpect(status().isCreated()));
    UUID rubric = UUID.fromString(created.path("rubric_version_id").asText());
    jdbc.update("update llm.golden_set_cases set reference_scores = '{\"otra\": 50}'::jsonb where golden_set_version_id = ?",
        UUID.fromString(created.path("golden_set_version_id").asText()));

    var problem = body(mvc.perform(asHumanTeacher(post(path(course, "rubrics/" + rubric + "/publish")), course)
        .header("Idempotency-Key", UUID.randomUUID().toString()).header("X-Request-Id", "req-pub3"))
        .andExpect(status().isUnprocessableEntity()));
    assertThat(problem.toString()).contains("LLM_GOLDEN_SET_REFERENCES_INCOMPLETE");
    assertThat(count("select count(*) from llm.rubric_version_v2 where id = ? and state = 'DRAFT'", rubric))
        .isEqualTo(1);
  }

  @Test
  void aChallengeBundleCreatesADraftLinkedToTheChallenge() throws Exception {
    UUID course = UUID.randomUUID();
    UUID key = UUID.randomUUID();
    var created = body(create(course, key, challengeV2()).andExpect(status().isCreated()));
    UUID draft = UUID.fromString(created.path("draft_id").asText());

    assertThat(count("select count(*) from llm.calibration_drafts where draft_id = ? and target_type = 'CHALLENGE'"
        + " and challenge_id is not null", draft)).isEqualTo(1);
  }

  private org.springframework.test.web.servlet.ResultActions createFor(UUID course, UUID key, String query, Object body)
      throws Exception {
    return mvc.perform(asHumanTeacher(post(path(course, "calibration-bundles") + query), course)
        .header("Idempotency-Key", key.toString()).header("X-Request-Id", "req-" + key)
        .content(json.writeValueAsString(body)));
  }

  @Test
  void aChallengeFileWithoutKindNorChallengeIdIsLoadedAgainstTheChallengeTheTeacherChose() throws Exception {
    UUID course = UUID.randomUUID();
    UUID chosen = UUID.randomUUID();
    ObjectNode file = (ObjectNode) challengeV2();
    file.remove("kind");
    file.remove("challenge_id");

    var created = body(createFor(course, UUID.randomUUID(), "?challenge_id=" + chosen, file)
        .andExpect(status().isCreated()));

    assertThat(created.path("challenge_id").asText()).isEqualTo(chosen.toString());
    assertThat(count("select count(*) from llm.calibration_drafts where draft_id = ? and target_type = 'CHALLENGE'"
        + " and challenge_id = ?", UUID.fromString(created.path("draft_id").asText()), chosen)).isEqualTo(1);
  }

  @Test
  void anOldChallengeFileWithTheRightChallengeIdKeepsWorkingWhenThatChallengeIsChosen() throws Exception {
    UUID course = UUID.randomUUID();
    ObjectNode file = (ObjectNode) challengeV2();
    UUID same = UUID.fromString(file.get("challenge_id").asText());

    var created = body(createFor(course, UUID.randomUUID(), "?challenge_id=" + same, file)
        .andExpect(status().isCreated()));

    assertThat(created.path("challenge_id").asText()).isEqualTo(same.toString());
  }

  @Test
  void aFileForAnotherChallengeIs422AtItsFieldAndCreatesNothing() throws Exception {
    UUID course = UUID.randomUUID();
    UUID chosen = UUID.randomUUID();

    var body = body(createFor(course, UUID.randomUUID(), "?challenge_id=" + chosen, challengeV2())
        .andExpect(status().isUnprocessableEntity()));

    assertThat(body.toString()).contains("RUBRIC_BUNDLE_INVALID").contains("BUNDLE_TARGET_MISMATCH")
        .contains("/challenge_id").contains(chosen.toString());
    assertThat(count("select count(*) from llm.rubric_families where course_id = ?", course)).isZero();
    assertThat(count("select count(*) from llm.calibration_drafts where course_id = ?", course)).isZero();
  }

  @Test
  void aChallengeFileAgainstTheWholeCourseIs422AndACourseFileAgainstAChallengeToo() throws Exception {
    UUID course = UUID.randomUUID();

    var toCourse = body(createFor(course, UUID.randomUUID(), "?kind=COURSE", challengeV2())
        .andExpect(status().isUnprocessableEntity()));
    var toChallenge = body(createFor(course, UUID.randomUUID(), "?challenge_id=" + UUID.randomUUID(),
        courseV2("Rúbrica del curso")).andExpect(status().isUnprocessableEntity()));

    assertThat(toCourse.toString()).contains("BUNDLE_TARGET_MISMATCH");
    assertThat(toChallenge.toString()).contains("BUNDLE_TARGET_MISMATCH");
    assertThat(count("select count(*) from llm.calibration_drafts where course_id = ?", course)).isZero();
  }

  @Test
  void validateWithAChosenTargetAnswers200WithTheMismatchOrCompletesWhatTheFileOmits() throws Exception {
    UUID course = UUID.randomUUID();
    ObjectNode omitted = (ObjectNode) challengeV2();
    omitted.remove("kind");
    omitted.remove("challenge_id");
    String url = path(course, "calibration-bundles:validate");

    var completed = body(mvc.perform(asHumanTeacher(post(url + "?challenge_id=" + UUID.randomUUID()), course)
        .content(omitted.toString())).andExpect(status().isOk()));
    var mismatch = body(mvc.perform(asHumanTeacher(post(url + "?challenge_id=" + UUID.randomUUID()), course)
        .content(challengeV2().toString())).andExpect(status().isOk()));
    var both = mvc.perform(asHumanTeacher(post(url + "?challenge_id=" + UUID.randomUUID() + "&kind=COURSE"), course)
        .content(omitted.toString())).andReturn().getResponse().getStatus();

    assertThat(completed.path("valid").asBoolean()).isTrue();
    assertThat(mismatch.path("valid").asBoolean()).isFalse();
    assertThat(mismatch.path("errors").get(0).path("code").asText()).isEqualTo("BUNDLE_TARGET_MISMATCH");
    assertThat(both).isEqualTo(422);
  }

  /** Doce casos que cubren los tres niveles de cada criterio solo mirando el set entero: los primeros seis
   * dejan «problema» sin ningún caso alto. Antes, validar decía que sí y crear respondía 422 LEVELS_MISSING. */
  @Test
  void aBundleThatCoversTheLevelsOnlyAsAWholeIsValidatedAndCreatedTheSame() throws Exception {
    UUID course = UUID.randomUUID();
    ObjectNode bundle = (ObjectNode) json.readTree(resource("/bundle/rubric-bundle-v2-course-pares-de-fuerza.json"));

    var validation = body(mvc.perform(asHumanTeacher(post(path(course, "calibration-bundles:validate")), course)
        .content(bundle.toString())).andExpect(status().isOk()));
    assertThat(validation.path("valid").asBoolean()).as(validation.toString()).isTrue();

    var created = body(create(course, UUID.randomUUID(), bundle).andExpect(status().isCreated()));
    UUID golden = UUID.fromString(created.path("golden_set_version_id").asText());
    assertThat(count("select count(*) from llm.golden_set_cases where golden_set_version_id = ?", golden))
        .isEqualTo(12);
  }

  /** Lo que :validate marca como error de cobertura es exactamente lo que impide crear: misma ruta, mismo código,
   * mismo criterio y mismos faltantes, y no se crea nada. */
  @Test
  void validateReturnsTheSameCoverageErrorsThatStopTheCreation() throws Exception {
    UUID course = UUID.randomUUID();
    ObjectNode bundle = (ObjectNode) json.readTree(resource("/bundle/rubric-bundle-v2-course-pares-de-fuerza.json"));
    // «que_hace» sin ningún caso alto ni bajo: solo notas medias.
    bundle.get("golden_cases").forEach(c -> ((ObjectNode) c.get("reference_scores")).put("que_hace", 60));

    var validation = body(mvc.perform(asHumanTeacher(post(path(course, "calibration-bundles:validate")), course)
        .content(bundle.toString())).andExpect(status().isOk()));
    var rejected = body(create(course, UUID.randomUUID(), bundle).andExpect(status().isUnprocessableEntity()));

    assertThat(validation.path("valid").asBoolean()).isFalse();
    assertThat(validation.path("errors")).isNotEmpty();
    // El 422 de crear lleva cada error en la forma de siempre del bundle (field y params.message);
    // la ruta, el código, el criterio, los faltantes y el texto son los mismos que devuelve :validate.
    assertThat(rejected.path("errors")).as(rejected.toString()).hasSameSizeAs(validation.path("errors"));
    for (int i = 0; i < validation.path("errors").size(); i++) {
      var shown = validation.path("errors").get(i);
      var refused = rejected.path("errors").get(i);
      assertThat(refused.path("field").asText()).isEqualTo(shown.path("path").asText());
      assertThat(refused.path("code").asText()).isEqualTo(shown.path("code").asText());
      assertThat(refused.path("params").path("criterion")).isEqualTo(shown.path("params").path("criterion"));
      assertThat(refused.path("params").path("missing")).isEqualTo(shown.path("params").path("missing"));
      assertThat(refused.path("params").path("message")).isEqualTo(shown.path("message"));
    }
    assertThat(validation.path("errors").get(0).path("code").asText()).isEqualTo("LEVELS_MISSING");
    assertThat(validation.path("errors").get(0).path("params").path("criterion").asText()).isEqualTo("que_hace");
    assertThat(count("select count(*) from llm.rubric_families where course_id = ?", course)).isZero();
    assertThat(count("select count(*) from llm.calibration_drafts where course_id = ?", course)).isZero();
  }

  @Test
  void aBundleWithSeveralErrorsIs422WithOneErrorPerPathAndNothingCreated() throws Exception {
    UUID course = UUID.randomUUID();
    ObjectNode broken = (ObjectNode) courseV2("Rúbrica rota");
    broken.put("kind", "NO_EXISTE");

    var body = body(create(course, UUID.randomUUID(), broken).andExpect(status().isUnprocessableEntity()));

    assertThat(body.toString()).contains("RUBRIC_BUNDLE_INVALID");
    assertThat(count("select count(*) from llm.rubric_families where course_id = ?", course)).isZero();
    assertThat(count("select count(*) from llm.calibration_drafts where course_id = ?", course)).isZero();
  }

  @Test
  void theSameIdempotencyKeyReturnsTheDraftCreatedBefore() throws Exception {
    UUID course = UUID.randomUUID();
    UUID key = UUID.randomUUID();
    var first = body(create(course, key, courseV2("Rúbrica repetida")).andExpect(status().isCreated()));

    var second = body(create(course, key, courseV2("Rúbrica repetida")).andExpect(status().isCreated()));

    assertThat(second.path("draft_id").asText()).isEqualTo(first.path("draft_id").asText());
    assertThat(count("select count(*) from llm.calibration_drafts where course_id = ?", course)).isEqualTo(1);
  }

  @Test
  void aFailureInTheMiddleRollsBackEverythingIncludingTheDraft() throws Exception {
    UUID course = UUID.randomUUID();
    doThrow(new IllegalStateException("falla simulada al agregar el caso"))
        .when(goldenSetsSpy).addCaseOfValidatedSet(any(), any(), any(), any());

    mvc.perform(asHumanTeacher(post(path(course, "calibration-bundles")), course)
        .header("Idempotency-Key", UUID.randomUUID().toString()).header("X-Request-Id", "req-rollback")
        .content(courseV2("Rúbrica con falla").toString()))
        .andExpect(status().is5xxServerError());

    assertThat(count("select count(*) from llm.rubric_families where course_id = ?", course)).isZero();
    assertThat(count("select count(*) from llm.golden_set_families where course_id = ?", course)).isZero();
    assertThat(count("select count(*) from llm.calibration_drafts where course_id = ?", course)).isZero();
  }

  @Test
  void aTeacherWithoutCohortGetsForbiddenAndCreatesNothing() throws Exception {
    UUID course = UUID.randomUUID();

    mvc.perform(humanTeacher(post(path(course, "calibration-bundles")))
        .header("Idempotency-Key", UUID.randomUUID().toString()).header("X-Request-Id", "req-403")
        .content(courseV2("Rúbrica ajena").toString()))
        .andExpect(status().isForbidden());

    assertThat(count("select count(*) from llm.calibration_drafts where course_id = ?", course)).isZero();
  }

  @Test
  void aDraftWithoutIdempotencyKeyIsUnprocessable() throws Exception {
    UUID course = UUID.randomUUID();
    mvc.perform(asHumanTeacher(post(path(course, "calibration-bundles")), course)
        .content(courseV2("Sin clave").toString()))
        .andExpect(status().isUnprocessableEntity());
  }

  private void seedCertifiedCalibrationTarget() {
    var encrypted = crypto.encrypt("{}");
    UUID credentialId = UUID.randomUUID();
    jdbc.update("insert into llm.provider_credentials (organization_id, id, provider_key, display_name, public_configuration,"
            + " encrypted_secrets, secret_nonce, secret_mask, created_by_user_id, state)"
            + " values ('a0000000-0000-4000-8000-000000000001'::uuid, ?, 'fake', ?, '{}'::jsonb, ?, ?, 'fake', ?, 'ACTIVE')",
        credentialId, "bundle-draft-" + credentialId, encrypted.value(), encrypted.nonce(), TEACHER);
    jdbc.update("update llm.model_deployments set calibration_target=false where calibration_target");
    jdbc.update("insert into llm.model_deployments (id, credential_id, provider_key, adapter_version, model_id,"
            + " model_version, capabilities, evaluator_state, calibration_target) values (?, ?, 'fake', '1', ?,"
            + " 'provider-managed', cast(? as jsonb), 'CANDIDATE', true)",
        UUID.randomUUID(), credentialId, "bundle-draft-model-" + credentialId,
        "{\"kind\":\"chat\",\"context_window_tokens\":131072,\"tokenizer_id\":\"utf8-codepoint/4\","
            + "\"snapshot_version\":\"deployment-capabilities/1\",\"signature\":\"sha256:" + "0".repeat(64)
            + "\",\"observed_at\":\"2026-10-22T05:30:00Z\"}");
  }
}
