package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseCalibrationPermissionPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.AuthoringJobRunner;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases.CopilotCaseService;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn.CopilotDraftJson;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotSession;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotStage;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurn;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurnKind;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurnStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta;
import ar.edu.utn.frc.tup.piv.llm.provider.fake.FakeProviderAdapter;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Casos del copiloto de punta a punta contra Postgres real: se piden tres casos por puntaje objetivo, la cola los
 * escribe con el modelo fake del copiloto, y después se ensayan todos con el modelo de calibración del curso. La
 * referencia (reference_scores) es el objetivo y el ensayo no la toca.
 */
@Import(TestCourseOwnershipConfiguration.class)
class CopilotCaseQueueIT extends AbstractIntegrationIT {

  private static final Instant NOW = Instant.now();
  private static final CallerIdentity ACTOR =
      new CallerIdentity("bff", TEACHER, "req-casos", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");

  @Autowired private AuthoringJobRunner runner;
  @Autowired private CopilotCaseService cases;
  @Autowired private CopilotSessionStore store;
  @Autowired private ObjectMapper mapper;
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
        credentialId, "copilot-cases-" + credentialId, encrypted.value(), encrypted.nonce(), TEACHER);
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
    // La asignación del copiloto se siembra con commit en la base compartida: se quita para no afectar otros IT.
    jdbc.update("delete from llm.function_model_config where organization_id = ? and function = 'calibration_copilot'",
        TestOrganization.ID);
  }

  @Test
  void tresCasosSeEscribenPorLaColaYSeEnsayanTodosSinTocarLaReferencia() {
    UUID course = UUID.randomUUID();
    CopilotSession session = newSession(course, CopilotStage.CASES);

    CopilotTurn generate = cases.generate(session, session.revision(), List.of(
        target(80, 30), target(20, 90), target(50, 50)), ACTOR, UUID.randomUUID());
    assertThat(generate.kind()).isEqualTo(CopilotTurnKind.GENERATE_CASES);
    drain();

    CopilotTurn generated = store.findTurn(TestOrganization.ID, course, session.id(), generate.id()).orElseThrow();
    assertThat(generated.status()).isEqualTo(CopilotTurnStatus.SUCCEEDED);
    CopilotSession afterGenerate = store.find(TestOrganization.ID, course, session.id()).orElseThrow();
    JsonNode golden = afterGenerate.bundleDraft().get("golden_cases");
    assertThat(golden).hasSize(3);
    // Con target-mode=LEVELS (el default) cada puntaje pedido se guarda como la nota del ancla de su nivel:
    // 80 es alto (90) y 30 es bajo (25).
    assertThat(golden.get(0).path("reference_scores").path("claridad").asInt()).isEqualTo(90);
    assertThat(golden.get(0).path("reference_scores").path("autonomia").asInt()).isEqualTo(25);
    assertThat(golden.get(1).path("score_source").path("claridad").asText()).isEqualTo("TARGET");
    assertThat(afterGenerate.revision()).isEqualTo(session.revision() + 1);
    assertThat(afterGenerate.turnCount()).isEqualTo(session.turnCount());
    var statuses = CopilotDraftJson.metaOf(afterGenerate.draftMeta()).caseStatus();
    assertThat(statuses).hasSize(3);
    assertThat(statuses.get(2).rehearsal()).isEqualTo(CopilotDraftMeta.RehearsalState.NONE);

    CopilotTurn rehearse = cases.rehearse(afterGenerate, afterGenerate.revision(), null, ACTOR, UUID.randomUUID());
    assertThat(rehearse.kind()).isEqualTo(CopilotTurnKind.REHEARSE);
    drain();

    CopilotTurn rehearsed = store.findTurn(TestOrganization.ID, course, session.id(), rehearse.id()).orElseThrow();
    assertThat(rehearsed.status()).isEqualTo(CopilotTurnStatus.SUCCEEDED);
    CopilotSession afterRehearse = store.find(TestOrganization.ID, course, session.id()).orElseThrow();
    for (var status : CopilotDraftJson.metaOf(afterRehearse.draftMeta()).caseStatus()) {
      assertThat(status.rehearsal()).isEqualTo(CopilotDraftMeta.RehearsalState.DONE);
      assertThat(status.rehearsalScores()).isNotNull().containsOnlyKeys("claridad", "autonomia");
    }
    JsonNode goldenAfterRehearse = afterRehearse.bundleDraft().get("golden_cases");
    assertThat(goldenAfterRehearse).isEqualTo(golden);
  }

  @Test
  void conLaMismaClaveDevuelveElMismoTurnoYNoEncolaOtroTrabajo() {
    UUID course = UUID.randomUUID();
    CopilotSession session = newSession(course, CopilotStage.CASES);
    UUID key = UUID.randomUUID();

    CopilotTurn first = cases.generate(session, session.revision(), List.of(target(80, 30)), ACTOR, key);
    CopilotTurn second = cases.generate(session, session.revision(), List.of(target(80, 30)), ACTOR, key);

    assertThat(second.id()).isEqualTo(first.id());
    assertThat(second.jobId()).isEqualTo(first.jobId());
  }

  private void drain() {
    while (runner.runNext()) {
      // Corre lo encolado por este test.
    }
  }

  /** Los tres niveles con conducta y ejemplo; la nota de referencia la pone el código (25, 60, 90). */
  private void levels(ObjectNode dimension, String key) {
    ObjectNode levels = dimension.putObject("levels");
    levels.putObject("low").put("behavior", key + " conducta baja").put("example", "Ejemplo bajo")
        .put("reference_score", 25);
    levels.putObject("medium").put("behavior", key + " conducta media").put("example", "Ejemplo medio")
        .put("reference_score", 60);
    levels.putObject("high").put("behavior", key + " conducta alta").put("example", "Ejemplo alto")
        .put("reference_score", 90);
  }

  private CopilotSession newSession(UUID course, CopilotStage stage) {
    ObjectNode bundle = mapper.createObjectNode().put("schema_version", 2).put("kind", "COURSE");
    bundle.put("teacher_prompt", "Evaluá la autonomía y la claridad.");
    var dimensions = bundle.putArray("dimensions");
    levels(dimensions.addObject().put("key", "claridad").put("name", "Claridad").put("weight", 60)
        .put("description", "Explica con claridad lo que hace."), "claridad");
    levels(dimensions.addObject().put("key", "autonomia").put("name", "Autonomía").put("weight", 40)
        .put("description", "Trabaja por su cuenta."), "autonomia");
    bundle.putArray("golden_cases");
    return store.createOrGetActive(new CopilotSession(UUID.randomUUID(), TestOrganization.ID, course, null, TEACHER,
        stage, bundle, CopilotDraftJson.toJson(CopilotDraftMeta.empty(), null, List.of()), 0, 0, NOW, NOW,
        NOW.plusSeconds(86_400L * 30))).session();
  }

  private static Map<String, Integer> target(int claridad, int autonomia) {
    return Map.of("claridad", claridad, "autonomia", autonomia);
  }
}
