package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseCalibrationPermissionPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.AuthoringJobRunner;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import ar.edu.utn.frc.tup.piv.llm.provider.fake.FakeProviderAdapter;
import ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Smoke de cierre de la ola KA: el copiloto de calibración recorrido solo por
 * HTTP (MockMvc con la seguridad real) contra Postgres y el proveedor falso,
 * con la cola corrida a mano.
 */
class CopilotSmokeIT extends AbstractIntegrationIT {

  private static final String TRACEPARENT = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
  private static final String[] INTERNAL_MARKERS = {
      "Exception", "java.", "org.springframework", "ar.edu", "SQL", "jdbc", "llm.", "\tat ", "stack", "select "
  };
  private static final List<String> DIMENSIONS = List.of("claridad", "autonomia", "rigor");

  @Autowired private AuthoringJobRunner runner;
  @MockitoBean CourseCalibrationPermissionPort calibrationPermissions;

  @BeforeEach
  void models() {
    seedFakeFunctionAssignment("calibration_copilot", FakeProviderAdapter.CALIBRATION_COPILOT_MODEL_ID);
    lenient().when(calibrationPermissions.permissionOf(any())).thenReturn(CalibrationPermission.ALLOWED);
    var encrypted = crypto.encrypt("{}");
    UUID credentialId = UUID.randomUUID();
    jdbc.update("insert into llm.provider_credentials (organization_id, id, provider_key, display_name,"
            + " public_configuration, encrypted_secrets, secret_nonce, secret_mask, created_by_user_id, state)"
            + " values ('a0000000-0000-4000-8000-000000000001'::uuid, ?, 'fake', ?, '{}'::jsonb, ?, ?, 'fake', ?,"
            + " 'ACTIVE')",
        credentialId, "copilot-smoke-" + credentialId, encrypted.value(), encrypted.nonce(), TEACHER);
    jdbc.update("update llm.model_deployments set calibration_target=false where calibration_target");
    jdbc.update("insert into llm.model_deployments (id, credential_id, provider_key, adapter_version, model_id,"
            + " model_version, capabilities, evaluator_state, calibration_target)"
            + " values (?, ?, 'fake', '1', ?, 'provider-managed', cast(? as jsonb), 'CANDIDATE', true)",
        UUID.randomUUID(), credentialId, FakeProviderAdapter.EVALUATOR_MODEL_ID,
        "{\"kind\":\"chat\",\"context_window_tokens\":131072,\"tokenizer_id\":\"utf8-codepoint/4\","
            + "\"snapshot_version\":\"deployment-capabilities/1\",\"signature\":\"sha256:" + "0".repeat(64)
            + "\",\"observed_at\":\"2026-10-22T05:30:00Z\"}");
  }

  @AfterEach
  void noCalibrationTarget() {
    jdbc.update("update llm.model_deployments set calibration_target=false where calibration_target");
  }

  @Test
  void theWholeJourneyOverHttp() throws Exception {
    UUID course = UUID.randomUUID();

    // 1. Crear (201) con apertura en pending_turn, repetir (200, la misma).
    var created = call(post(base(course) + "/sessions").content("{}"), course, 201);
    String sid = created.path("id").asText();
    assertThat(created.path("stage").asText()).isEqualTo("SCOPE");
    assertThat(created.path("course_id").asText()).isEqualTo(course.toString());
    assertThat(created.path("pending_turn").isObject()).isTrue();
    var again = call(post(base(course) + "/sessions").content("{}"), course, 200);
    assertThat(again.path("id").asText()).isEqualTo(sid);
    call(get(base(course) + "/sessions/active"), course, 200);
    drain();
    var afterOpening = call(get(base(course) + "/sessions/" + sid), course, 200);
    assertThat(afterOpening.path("turn_count").asInt()).isEqualTo(1);

    // 2. Turno (202), cola, GET del turno SUCCEEDED con la sesión.
    long revision = afterOpening.path("revision").asLong();
    var chatKey = UUID.randomUUID();
    var queued = call(post(base(course) + "/sessions/" + sid + "/turns")
        .header("Idempotency-Key", chatKey.toString())
        .content(turnBody("Quiero una evaluación rigurosa de la claridad", revision, null)), course, 202);
    assertThat(queued.path("status").asText()).isEqualTo("PENDING");
    var sameTurn = call(post(base(course) + "/sessions/" + sid + "/turns")
        .header("Idempotency-Key", chatKey.toString())
        .content(turnBody("Quiero una evaluación rigurosa de la claridad", revision, null)), course, 202);
    assertThat(sameTurn.path("id").asText()).isEqualTo(queued.path("id").asText());
    drain();
    var answered = call(get(base(course) + "/sessions/" + sid + "/turns/" + queued.path("id").asText()), course, 200);
    assertThat(answered.path("turn").path("status").asText()).isEqualTo("SUCCEEDED");
    assertThat(answered.path("session").isObject()).isTrue();
    assertThat(answered.path("session").path("turn_count").asInt()).isEqualTo(2);
    revision = answered.path("session").path("revision").asLong();

    // 3. PATCH: tres dimensiones con peso 100.
    ArrayNode dimensions = json.createArrayNode();
    upsert(dimensions, "claridad", "Claridad", 40);
    upsert(dimensions, "autonomia", "Autonomía", 30);
    upsert(dimensions, "rigor", "Rigor", 30);
    dimensions.addObject().put("op", "set_skills_decision").put("use_skills", false);
    var withDimensions = patchDraft(course, sid, revision, dimensions, 200);
    assertThat(withDimensions.path("revision").asLong()).isGreaterThan(revision);
    assertThat(withDimensions.path("turn_count").asInt()).isEqualTo(2);
    revision = withDimensions.path("revision").asLong();
    assertThat(withDimensions.path("bundle_draft").path("dimensions")).hasSize(3);

    // 4. Etapas: SCOPE → FOCUS → CRITERIA; SKILLS sin niveles es un salto inválido (409).
    stage(course, sid, "FOCUS", revision, 200);
    drain();
    revision = call(get(base(course) + "/sessions/" + sid), course, 200).path("revision").asLong();
    stage(course, sid, "CRITERIA", revision, 200);
    drain();
    revision = call(get(base(course) + "/sessions/" + sid), course, 200).path("revision").asLong();
    var incomplete = stage(course, sid, "SKILLS", revision, 409);
    assertProblem(incomplete, "COPILOT_STAGE_INCOMPLETE");
    assertThat(call(get(base(course) + "/sessions/" + sid), course, 200).path("stage").asText()).isEqualTo("CRITERIA");

    // 5. Niveles completos para las tres dimensiones y descripción.
    ArrayNode levels = json.createArrayNode();
    for (String key : DIMENSIONS) {
      ObjectNode op = levels.addObject().put("op", "set_levels").put("key", key);
      for (String level : List.of("low", "medium", "high")) {
        op.putObject(level).put("behavior", "Conducta " + level + " de " + key)
            .put("example", "Ejemplo " + level + " de " + key);
      }
    }
    levels.addObject().put("op", "upsert_dimension").put("key", "claridad").put("name", "Claridad")
        .put("weight", 40).put("description", "Explica con precisión lo que hace y por qué.");
    var withLevels = patchDraft(course, sid, revision, levels, 200);
    revision = withLevels.path("revision").asLong();
    for (String key : DIMENSIONS) {
      assertThat(withLevels.at("/bundle_draft/dimensions").toString()).contains(key);
    }
    for (String next : List.of("SKILLS", "CASES")) {
      var moved = stage(course, sid, next, revision, 200);
      assertThat(moved.path("stage").asText()).isEqualTo(next);
      drain();
      revision = call(get(base(course) + "/sessions/" + sid), course, 200).path("revision").asLong();
    }

    // 6. Turno con foco sobre un nivel. El fake responde siempre un parche fuera del foco
    // (set_teacher_prompt): el turno termina FAILED sin tocar el borrador ni sumar revisión.
    String focus = "dimensions[claridad].levels.low";
    var focusKey = UUID.randomUUID();
    var focusTurn = call(post(base(course) + "/sessions/" + sid + "/turns")
        .header("Idempotency-Key", focusKey.toString())
        .content(turnBody("Hacé más concreto el nivel bajo", revision, focus)), course, 202);
    drain();
    var focusResult = call(get(base(course) + "/sessions/" + sid + "/turns/" + focusTurn.path("id").asText()),
        course, 200);
    assertThat(focusResult.path("turn").path("status").asText()).isEqualTo("FAILED");
    assertThat(focusResult.path("turn").path("error_code").asText()).isEqualTo("COPILOT_INVALID_RESPONSE");
    JsonNode afterFocus = focusResult.path("session");
    assertThat(afterFocus.path("revision").asLong()).isEqualTo(revision);
    assertThat(afterFocus.path("bundle_draft")).isEqualTo(withLevels.path("bundle_draft"));
    assertThat(afterFocus.path("turn_count").asInt()).isEqualTo(6);
    // Reintento con la misma clave: vuelve a PENDING con el mismo id y sin error.
    var retried = call(post(base(course) + "/sessions/" + sid + "/turns")
        .header("Idempotency-Key", focusKey.toString())
        .content(turnBody("Hacé más concreto el nivel bajo", revision, focus)), course, 202);
    assertThat(retried.path("id").asText()).isEqualTo(focusTurn.path("id").asText());
    assertThat(retried.path("status").asText()).isEqualTo("PENDING");
    assertThat(retried.path("error_code").isNull() || retried.path("error_code").isMissingNode()).isTrue();
    drain();
    assertThat(call(get(base(course) + "/sessions/" + sid + "/turns/" + retried.path("id").asText()), course, 200)
        .path("turn").path("status").asText()).isEqualTo("FAILED");

    // 7. Seis casos por defecto con cobertura de niveles (202), cola, borrador con 6 casos TARGET.
    var generate = call(post(base(course) + "/sessions/" + sid + "/cases:generate")
        .header("Idempotency-Key", UUID.randomUUID().toString())
        .content(casesBody(revision)), course, 202);
    // La fase y el progreso aparecen mientras el turno corre; al encolar (202) todavía no hay.
    assertThat(generate.path("status").asText()).isEqualTo("PENDING");
    drain();
    var generated = call(get(base(course) + "/sessions/" + sid + "/turns/" + generate.path("id").asText()),
        course, 200);
    assertThat(generated.path("turn").path("status").asText()).isEqualTo("SUCCEEDED");
    JsonNode generatedSession = generated.path("session");
    JsonNode goldenCases = generatedSession.path("bundle_draft").path("golden_cases");
    assertThat(goldenCases).hasSize(6);
    for (JsonNode goldenCase : goldenCases) {
      // Procedencia TARGET: la referencia es el objetivo pedido, en cada dimensión.
      for (String key : DIMENSIONS) {
        assertThat(goldenCase.path("score_source").path(key).asText()).isEqualTo("TARGET");
        assertThat(goldenCase.path("reference_scores").path(key).isNumber()).isTrue();
      }
    }
    revision = generatedSession.path("revision").asLong();
    assertThat(generatedSession.path("case_status")).hasSize(6);

    // 8. Confirmar la nota de los seis casos y pasar a REHEARSAL.
    ArrayNode confirm = json.createArrayNode();
    for (int index = 0; index < 6; index++) {
      confirm.addObject().put("op", "confirm_case_notes").put("case", index);
    }
    var confirmed = patchDraft(course, sid, revision, confirm, 200);
    revision = confirmed.path("revision").asLong();
    for (JsonNode status : confirmed.path("case_status")) {
      assertThat(status.path("status").asText()).isEqualTo("CONFIRMED");
    }
    JsonNode referenceBefore = confirmed.path("bundle_draft").path("golden_cases");
    stage(course, sid, "REHEARSAL", revision, 200);
    drain();
    revision = call(get(base(course) + "/sessions/" + sid), course, 200).path("revision").asLong();

    // 9. Ensayo de todos los casos: rehearsal DONE con puntajes; las notas de referencia no cambian.
    var rehearse = call(post(base(course) + "/sessions/" + sid + "/cases:rehearse")
        .header("Idempotency-Key", UUID.randomUUID().toString())
        .content("{\"revision\":" + revision + "}"), course, 202);
    assertThat(rehearse.path("status").asText()).isEqualTo("PENDING");
    drain();
    var rehearsed = call(get(base(course) + "/sessions/" + sid + "/turns/" + rehearse.path("id").asText()),
        course, 200);
    assertThat(rehearsed.path("turn").path("status").asText()).isEqualTo("SUCCEEDED");
    JsonNode rehearsedSession = rehearsed.path("session");
    for (JsonNode status : rehearsedSession.path("case_status")) {
      assertThat(status.path("rehearsal").asText()).isEqualTo("DONE");
      assertThat(status.path("rehearsal_scores").isObject()).isTrue();
    }
    assertThat(rehearsedSession.path("bundle_draft").path("golden_cases")).isEqualTo(referenceBefore);
    revision = rehearsedSession.path("revision").asLong();

    // 10. SUMMARY, aprobar el resumen y ver el checklist.
    stage(course, sid, "SUMMARY", revision, 200);
    drain();
    revision = call(get(base(course) + "/sessions/" + sid), course, 200).path("revision").asLong();
    ArrayNode approve = json.createArrayNode();
    approve.addObject().put("op", "approve_summary");
    var approved = patchDraft(course, sid, revision, approve, 200);
    revision = approved.path("revision").asLong();
    assertThat(approved.path("summary_approved").asBoolean()).isTrue();
    assertThat(checklistItem(approved, "SUMMARY", "SUMMARY_APPROVED").path("done").asBoolean()).isTrue();

    // 11. Entrega: 200 con el borrador creado por B3; repetirla devuelve el mismo; la sesión queda en DONE.
    String handoffBody = "{\"revision\":" + revision + "}";
    var handoff = call(post(base(course) + "/sessions/" + sid + "/handoff").content(handoffBody), course, 200);
    String draftId = handoff.path("calibration_draft_id").asText();
    assertThat(java.util.UUID.fromString(draftId)).isNotNull();
    assertThat(call(post(base(course) + "/sessions/" + sid + "/handoff").content(handoffBody), course, 200)
        .path("calibration_draft_id").asText()).isEqualTo(draftId);
    var done = call(get(base(course) + "/sessions/" + sid), course, 200);
    assertThat(done.path("stage").asText()).isEqualTo("DONE");
    assertThat(done.path("revision").asLong()).isEqualTo(revision + 1);
    // Una sesión entregada ya no admite escrituras (409) y se abandona (204).
    assertProblem(call(post(base(course) + "/sessions/" + sid + "/stage")
        .content("{\"stage\":\"REHEARSAL\",\"revision\":" + (revision + 1) + "}"), course, 409),
        "COPILOT_REVISION_CONFLICT");
    mvc.perform(withIdentity(delete(base(course) + "/sessions/" + sid), course))
        .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isNoContent());
    assertProblem(call(get(base(course) + "/sessions/" + sid), course, 404), "COPILOT_SESSION_NOT_FOUND");
  }

  @Test
  void aChallengeSessionGoesOverTheSameRoutesAndExposesItsRubricAndCalibrationState() throws Exception {
    UUID course = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();

    // Sesión de desafío en un curso sin calibración activa: rúbrica propia, nada que heredar, no congelado.
    var created = call(post(base(course) + "/sessions").content("{\"challenge_id\":\"" + challenge + "\"}"),
        course, 201);
    String sid = created.path("id").asText();
    assertThat(created.path("challenge_id").asText()).isEqualTo(challenge.toString());
    assertThat(created.path("bundle_draft").path("kind").asText()).isEqualTo("CHALLENGE");
    assertThat(created.path("own_rubric").asBoolean(false)).isTrue();
    assertThat(created.path("course_calibration_active").asBoolean(true)).isFalse();
    assertThat(created.path("challenge_frozen").asBoolean(true)).isFalse();
    assertThat(created.path("skills_decision").asText()).isEqualTo("INHERIT");
    call(get(base(course) + "/sessions/active").param("challenge_id", challenge.toString()), course, 200);
    drain();
    long challengeRevision = call(get(base(course) + "/sessions/" + sid), course, 200).path("revision").asLong();

    // Heredar no se puede elegir: 400 con el motivo por ruta y la sesión sin cambios.
    ArrayNode inherit = json.createArrayNode();
    inherit.addObject().put("op", "set_scope").put("kind", "CHALLENGE").put("challenge_id", challenge.toString())
        .put("own_rubric", false);
    var rejected = patchDraft(course, sid, challengeRevision, inherit, 400);
    assertProblem(rejected, "COPILOT_VALIDATION");
    assertThat(rejected.path("errors").toString()).contains("CHALLENGE_RUBRIC_NOT_INHERITABLE");
    assertThat(call(get(base(course) + "/sessions/" + sid), course, 200).path("revision").asLong())
        .isEqualTo(challengeRevision);

    // Con rúbrica propia se arma como la de un curso; entregar antes de tiempo da 409.
    ArrayNode own = json.createArrayNode();
    upsert(own, "razonamiento", "Razonamiento", 100);
    var edited = patchDraft(course, sid, challengeRevision, own, 200);
    assertThat(edited.path("bundle_draft").path("dimensions")).hasSize(1);
    assertProblem(call(post(base(course) + "/sessions/" + sid + "/handoff")
        .content("{\"revision\":" + edited.path("revision").asLong() + "}"), course, 409),
        "COPILOT_STAGE_INCOMPLETE");

    // Una sesión de curso no trae esos campos.
    var courseSession = call(post(base(course) + "/sessions").content("{}"), course, 201);
    assertThat(courseSession.has("own_rubric")).isFalse();
    assertThat(courseSession.has("course_calibration_active")).isFalse();
    assertThat(courseSession.has("challenge_frozen")).isFalse();
  }

  @Test
  void errorsAreProblemDetailsWithoutInternals() throws Exception {
    UUID course = UUID.randomUUID();
    var session = call(post(base(course) + "/sessions").content("{}"), course, 201);
    String sid = session.path("id").asText();
    drain();
    long revision = call(get(base(course) + "/sessions/" + sid), course, 200).path("revision").asLong();
    String turns = base(course) + "/sessions/" + sid + "/turns";

    // Sin Idempotency-Key (o con una que no es UUID): 400.
    assertProblem(call(post(turns).content(turnBody("Hola", revision, null)), course, 400), "COPILOT_VALIDATION");
    assertProblem(call(post(turns).header("Idempotency-Key", "no-es-uuid")
        .content(turnBody("Hola", revision, null)), course, 400), "COPILOT_VALIDATION");
    assertProblem(call(patch(base(course) + "/sessions/" + sid + "/draft")
        .content("{\"revision\":" + revision + ",\"patch\":[]}"), course, 400), "COPILOT_VALIDATION");

    // Texto de 2001 caracteres: 400.
    assertProblem(call(post(turns).header("Idempotency-Key", UUID.randomUUID().toString())
        .content(turnBody("a".repeat(2001), revision, null)), course, 400), "COPILOT_VALIDATION");

    // Revisión vieja: 409 con la revisión vigente.
    var stale = call(post(turns).header("Idempotency-Key", UUID.randomUUID().toString())
        .content(turnBody("Hola", revision + 5, null)), course, 409);
    assertProblem(stale, "COPILOT_REVISION_CONFLICT");
    assertThat(stale.path("current_revision").asLong()).isEqualTo(revision);

    // Operación fuera de la lista o set_case_note sin caso: 400, y el borrador no cambia.
    ArrayNode unknown = json.createArrayNode();
    unknown.addObject().put("op", "drop_everything");
    assertProblem(patchDraft(course, sid, revision, unknown, 400), "COPILOT_VALIDATION");
    assertThat(call(get(base(course) + "/sessions/" + sid), course, 200).path("revision").asLong())
        .isEqualTo(revision);

    // Sesión de otro docente: 404 en lectura, turno, parche y borrado.
    UUID otherTeacher = UUID.randomUUID();
    assertProblem(callAs(otherTeacher, get(base(course) + "/sessions/" + sid), course, 404),
        "COPILOT_SESSION_NOT_FOUND");
    assertProblem(callAs(otherTeacher, post(turns).header("Idempotency-Key", UUID.randomUUID().toString())
        .content(turnBody("Hola", revision, null)), course, 404), "COPILOT_SESSION_NOT_FOUND");
    assertProblem(callAs(otherTeacher, delete(base(course) + "/sessions/" + sid), course, 404),
        "COPILOT_SESSION_NOT_FOUND");
    assertProblem(call(get(base(course) + "/sessions/" + UUID.randomUUID() + "/turns/" + UUID.randomUUID()),
        course, 404), "COPILOT_SESSION_NOT_FOUND");
    assertProblem(call(get(base(course) + "/sessions/" + sid + "/turns/" + UUID.randomUUID()), course, 404),
        "COPILOT_TURN_NOT_FOUND");
    // Sigue siendo del docente original.
    call(get(base(course) + "/sessions/" + sid), course, 200);

    // Un turno en curso bloquea otro.
    var first = call(post(turns).header("Idempotency-Key", UUID.randomUUID().toString())
        .content(turnBody("Primero", revision, null)), course, 202);
    assertProblem(call(post(turns).header("Idempotency-Key", UUID.randomUUID().toString())
        .content(turnBody("Segundo", revision, null)), course, 409), "COPILOT_TURN_IN_PROGRESS");
    drain();
    assertThat(call(get(turns + "/" + first.path("id").asText()), course, 200).path("turn").path("status").asText())
        .isEqualTo("SUCCEEDED");
  }

  @Test
  void aFailedTurnRetriedWithTheSameKeyGoesBackToPending() throws Exception {
    UUID course = UUID.randomUUID();
    var session = call(post(base(course) + "/sessions").content("{}"), course, 201);
    String sid = session.path("id").asText();
    drain();
    long revision = call(get(base(course) + "/sessions/" + sid), course, 200).path("revision").asLong();
    String turns = base(course) + "/sessions/" + sid + "/turns";
    UUID key = UUID.randomUUID();

    // El modelo asignado no existe: el proveedor falla y el turno queda FAILED, no es un error HTTP.
    seedFakeFunctionAssignment("calibration_copilot", "fake-modelo-inexistente");
    var queued = call(post(turns).header("Idempotency-Key", key.toString())
        .content(turnBody("Hola", revision, null)), course, 202);
    drain();
    var failed = call(get(turns + "/" + queued.path("id").asText()), course, 200);
    assertThat(failed.path("turn").path("status").asText()).isEqualTo("FAILED");
    assertThat(failed.path("turn").path("error_code").asText()).startsWith("COPILOT_");
    assertThat(failed.path("session").path("revision").asLong()).isEqualTo(revision);
    assertThat(failed.path("session").path("turn_count").asInt()).isEqualTo(1);

    // Se arregla el modelo y Reintentar reenvía lo mismo: mismo turno, otra vez PENDING y luego SUCCEEDED.
    seedFakeFunctionAssignment("calibration_copilot", FakeProviderAdapter.CALIBRATION_COPILOT_MODEL_ID);
    var retried = call(post(turns).header("Idempotency-Key", key.toString())
        .content(turnBody("Hola", revision, null)), course, 202);
    assertThat(retried.path("id").asText()).isEqualTo(queued.path("id").asText());
    assertThat(retried.path("status").asText()).isEqualTo("PENDING");
    assertThat(retried.path("error_code").isNull() || retried.path("error_code").isMissingNode()).isTrue();
    drain();
    var done = call(get(turns + "/" + queued.path("id").asText()), course, 200);
    assertThat(done.path("turn").path("status").asText()).isEqualTo("SUCCEEDED");
    assertThat(done.path("session").path("turn_count").asInt()).isEqualTo(2);
  }

  @Test
  void onlyATeacherOfTheCourseWithWritePermissionGetsIn() throws Exception {
    UUID course = UUID.randomUUID();
    UUID other = UUID.randomUUID();
    String create = base(course) + "/sessions";
    String turns = create + "/" + UUID.randomUUID() + "/turns";
    String body = turnBody("Hola", 0, null);

    // Sin el permiso (rol de alumno, aunque figure en el curso): 403 en crear y en mandar un turno.
    CURSOS_DEL_DOCENTE.add(course);
    assertForbidden(plain(post(create), other, "STUDENT").content("{}"));
    assertForbidden(plain(post(turns), other, "STUDENT").header("Idempotency-Key", UUID.randomUUID().toString())
        .content(body));

    // Docente de otro curso: 403 en crear y en mandar un turno.
    UUID outsider = UUID.randomUUID();
    assertForbidden(asHumanTeacher(post(create), outsider).header("X-Request-Id", "req-" + UUID.randomUUID())
        .header("traceparent", TRACEPARENT).content("{}"));
    assertForbidden(asHumanTeacher(post(turns), outsider).header("X-Request-Id", "req-" + UUID.randomUUID())
        .header("traceparent", TRACEPARENT).header("Idempotency-Key", UUID.randomUUID().toString()).content(body));

    // Docente con el curso en solo lectura: no puede escribir.
    CURSOS_SOLO_LECTURA.add(course);
    try {
      assertForbidden(plain(post(create), GatewayHeaders.PROFESSOR_READ_ONLY, "PROFESSOR_READ_ONLY").content("{}"));
    } finally {
      CURSOS_SOLO_LECTURA.remove(course);
    }

    // Sin credenciales: 401 o 403.
    int status = mvc.perform(post(create).contentType(MediaType.APPLICATION_JSON).content("{}"))
        .andReturn().getResponse().getStatus();
    assertThat(status).isIn(401, 403);
  }

  @Test
  void aCourseWithAiRequestedAndPendingCalibrationRunsTheWholeCopilot() throws Exception {
    // IA pedida y calibración PENDING: ai_enabled sigue apagado, pero Cursos autoriza calibrar.
    lenient().when(modes.modeOf(any())).thenReturn(ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode.NO_AI);
    lenient().when(calibrationPermissions.permissionOf(any())).thenReturn(CalibrationPermission.ALLOWED);
    UUID course = UUID.randomUUID();

    var created = call(post(base(course) + "/sessions").content("{}"), course, 201);
    String sid = created.path("id").asText();
    drain();
    long revision = call(get(base(course) + "/sessions/" + sid), course, 200).path("revision").asLong();

    var queued = call(post(base(course) + "/sessions/" + sid + "/turns")
        .header("Idempotency-Key", UUID.randomUUID().toString())
        .content(turnBody("Quiero una evaluación rigurosa de la claridad", revision, null)), course, 202);
    drain();
    var answered = call(get(base(course) + "/sessions/" + sid + "/turns/" + queued.path("id").asText()), course, 200);
    assertThat(answered.path("turn").path("status").asText()).isEqualTo("SUCCEEDED");
    revision = answered.path("session").path("revision").asLong();

    ArrayNode setup = json.createArrayNode();
    upsert(setup, "claridad", "Claridad", 40);
    upsert(setup, "autonomia", "Autonomía", 30);
    upsert(setup, "rigor", "Rigor", 30);
    setup.addObject().put("op", "set_skills_decision").put("use_skills", false);
    for (String key : DIMENSIONS) {
      ObjectNode op = setup.addObject().put("op", "set_levels").put("key", key);
      for (String level : List.of("low", "medium", "high")) {
        op.putObject(level).put("behavior", "Conducta " + level + " de " + key)
            .put("example", "Ejemplo " + level + " de " + key);
      }
    }
    revision = patchDraft(course, sid, revision, setup, 200).path("revision").asLong();
    for (String next : List.of("FOCUS", "CRITERIA", "SKILLS", "CASES")) {
      stage(course, sid, next, revision, 200);
      drain();
      revision = call(get(base(course) + "/sessions/" + sid), course, 200).path("revision").asLong();
    }

    var generate = call(post(base(course) + "/sessions/" + sid + "/cases:generate")
        .header("Idempotency-Key", UUID.randomUUID().toString()).content(casesBody(revision)), course, 202);
    drain();
    var generated = call(get(base(course) + "/sessions/" + sid + "/turns/" + generate.path("id").asText()),
        course, 200);
    assertThat(generated.path("turn").path("status").asText()).isEqualTo("SUCCEEDED");
    assertThat(generated.path("session").path("bundle_draft").path("golden_cases")).hasSize(6);
    revision = generated.path("session").path("revision").asLong();

    ArrayNode confirm = json.createArrayNode();
    for (int index = 0; index < 6; index++) {
      confirm.addObject().put("op", "confirm_case_notes").put("case", index);
    }
    revision = patchDraft(course, sid, revision, confirm, 200).path("revision").asLong();
    stage(course, sid, "REHEARSAL", revision, 200);
    drain();
    revision = call(get(base(course) + "/sessions/" + sid), course, 200).path("revision").asLong();

    var rehearse = call(post(base(course) + "/sessions/" + sid + "/cases:rehearse")
        .header("Idempotency-Key", UUID.randomUUID().toString())
        .content("{\"revision\":" + revision + "}"), course, 202);
    drain();
    var rehearsed = call(get(base(course) + "/sessions/" + sid + "/turns/" + rehearse.path("id").asText()),
        course, 200);
    assertThat(rehearsed.path("turn").path("status").asText()).isEqualTo("SUCCEEDED");
    for (JsonNode status : rehearsed.path("session").path("case_status")) {
      assertThat(status.path("rehearsal").asText()).isEqualTo("DONE");
    }
  }

  @Test
  void theCopilotMapsTheCalibrationPermissionToHttpErrors() throws Exception {
    UUID course = UUID.randomUUID();
    lenient().when(modes.modeOf(any())).thenReturn(ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode.NO_AI);

    lenient().when(calibrationPermissions.permissionOf(any())).thenReturn(CalibrationPermission.DENIED);
    call(post(base(course) + "/sessions").content("{}"), course, 403);
    lenient().when(calibrationPermissions.permissionOf(any())).thenReturn(CalibrationPermission.NOT_FOUND);
    call(post(base(course) + "/sessions").content("{}"), course, 404);
    lenient().when(calibrationPermissions.permissionOf(any())).thenReturn(CalibrationPermission.UNAVAILABLE);
    call(post(base(course) + "/sessions").content("{}"), course, 503);
  }

  // ---- ayudas ----

  private String base(UUID course) {
    return "/api/llm/courses/" + course + "/calibration-copilot";
  }

  private MockHttpServletRequestBuilder withIdentity(MockHttpServletRequestBuilder request, UUID course) {
    return asHumanTeacher(request, course)
        .header("X-Request-Id", "req-" + UUID.randomUUID())
        .header("traceparent", TRACEPARENT);
  }

  private MockHttpServletRequestBuilder plain(MockHttpServletRequestBuilder request, UUID user, String role) {
    return GatewayHeaders.humanAs(user, role).apply(request)
        .header("X-Organization-Id", TestOrganization.ID.toString())
        .header("X-Request-Id", "req-" + UUID.randomUUID())
        .header("traceparent", TRACEPARENT)
        .contentType(MediaType.APPLICATION_JSON);
  }

  private JsonNode call(MockHttpServletRequestBuilder request, UUID course, int expected) throws Exception {
    return read(withIdentity(request, course), expected);
  }

  private JsonNode callAs(UUID user, MockHttpServletRequestBuilder request, UUID course, int expected)
      throws Exception {
    CURSOS_DEL_DOCENTE.add(course);
    return read(plain(request, user, "PROFESSOR").header("X-Teacher-Course-Ids", course.toString()), expected);
  }

  private JsonNode read(MockHttpServletRequestBuilder request, int expected) throws Exception {
    var response = mvc.perform(request).andReturn().getResponse();
    String content = response.getContentAsString();
    assertThat(response.getStatus()).as("status de %s", content).isEqualTo(expected);
    if (expected >= 400) {
      assertNoInternals(json.readTree(content));
    }
    return content.isBlank() ? json.createObjectNode() : json.readTree(content);
  }

  private void assertForbidden(MockHttpServletRequestBuilder request) throws Exception {
    var response = mvc.perform(request).andReturn().getResponse();
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(403);
    assertNoInternals(response.getContentAsString().isBlank() ? json.createObjectNode()
        : json.readTree(response.getContentAsString()));
  }

  private void assertProblem(JsonNode problem, String code) {
    assertThat(problem.path("code").asText()).isEqualTo(code);
    assertNoInternals(problem);
  }

  private static void assertNoInternals(JsonNode problem) {
    String detail = problem.path("detail").asText("");
    for (String marker : INTERNAL_MARKERS) {
      assertThat(detail).as("detail sin texto interno: %s", detail).doesNotContain(marker);
    }
    assertThat(problem.has("stackTrace")).isFalse();
    assertThat(problem.has("trace")).isFalse();
  }

  private JsonNode patchDraft(UUID course, String sid, long revision, ArrayNode ops, int expected) throws Exception {
    ObjectNode body = json.createObjectNode().put("revision", revision);
    body.set("patch", ops);
    return call(patch(base(course) + "/sessions/" + sid + "/draft")
        .header("Idempotency-Key", UUID.randomUUID().toString()).content(body.toString()), course, expected);
  }

  private JsonNode stage(UUID course, String sid, String stage, long revision, int expected) throws Exception {
    return call(post(base(course) + "/sessions/" + sid + "/stage")
        .content("{\"stage\":\"" + stage + "\",\"revision\":" + revision + "}"), course, expected);
  }

  private static String turnBody(String text, long revision, String focus) {
    return "{\"text\":\"" + text + "\",\"revision\":" + revision
        + (focus == null ? "" : ",\"focus\":\"" + focus + "\"") + "}";
  }

  // Seis casos: cada criterio tiene exactamente 2 objetivos bajos (20), 2 medios (50) y 2 altos (80).
  private static String casesBody(long revision) {
    return "{\"revision\":" + revision + ",\"cases\":["
        + "{\"targets\":{\"claridad\":80,\"autonomia\":20,\"rigor\":50}},"
        + "{\"targets\":{\"claridad\":20,\"autonomia\":80,\"rigor\":80}},"
        + "{\"targets\":{\"claridad\":50,\"autonomia\":50,\"rigor\":20}},"
        + "{\"targets\":{\"claridad\":80,\"autonomia\":50,\"rigor\":20}},"
        + "{\"targets\":{\"claridad\":20,\"autonomia\":20,\"rigor\":50}},"
        + "{\"targets\":{\"claridad\":50,\"autonomia\":80,\"rigor\":80}}]}";
  }

  private static void upsert(ArrayNode ops, String key, String name, int weight) {
    ops.addObject().put("op", "upsert_dimension").put("key", key).put("name", name).put("weight", weight)
        .put("description", "Criterio de " + name);
  }

  private static JsonNode checklistItem(JsonNode session, String stage, String code) {
    for (JsonNode group : session.path("checklist")) {
      if (stage.equals(group.path("stage").asText())) {
        for (JsonNode item : group.path("items")) {
          if (code.equals(item.path("code").asText())) {
            return item;
          }
        }
      }
    }
    throw new AssertionError("Falta el ítem " + code + " de " + stage + " en " + session.path("checklist"));
  }

  private void drain() {
    while (runner.runNext()) {
      // Corre lo encolado por este y otros tests del mismo contexto.
    }
  }
}
