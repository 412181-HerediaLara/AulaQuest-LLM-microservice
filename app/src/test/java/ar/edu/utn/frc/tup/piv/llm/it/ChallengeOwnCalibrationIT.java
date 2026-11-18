package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Calibración propia de un desafío por la vía nueva (B3, KD1 y KD6) contra Postgres real y el proveedor local: la
 * corrida se liga al desafío, se activa sola para ese desafío y nunca reemplaza al curso; un desafío congelado no se
 * reemplaza; el bundle puede heredar la rúbrica y las skills del curso.
 */
class ChallengeOwnCalibrationIT extends AbstractBundleCalibrationIT {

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
}
