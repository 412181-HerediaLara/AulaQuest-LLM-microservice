package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseCalibrationPermissionPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.AuthoringJobRunner;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotException;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotSessionService;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotSessionService.DraftCommand;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotSessionService.Ref;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotSessionService.TurnCommand;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases.CopilotCaseService;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn.CopilotDraftJson;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotSession;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurn;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurnStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta;
import ar.edu.utn.frc.tup.piv.llm.provider.fake.FakeProviderAdapter;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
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
 * Flujo completo del copiloto contra Postgres real y el modelo falso: crear la
 * sesión, mandar un mensaje y correr la cola, editar a mano sin consumir el
 * límite, cambiar de etapa, pedir casos, anotar uno, ensayar y abandonar.
 */
@Import(TestCourseOwnershipConfiguration.class)
class CopilotSessionFlowIT extends AbstractIntegrationIT {

  private static final CallerIdentity ACTOR =
      new CallerIdentity("bff", TEACHER, "req-sesion-it", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");

  @Autowired private AuthoringJobRunner runner;
  @Autowired private CopilotSessionService sessions;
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
        credentialId, "copilot-sesion-" + credentialId, encrypted.value(), encrypted.nonce(), TEACHER);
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
  void crearMensajeEditarEtapasCasosEnsayoYAbandonar() {
    UUID course = UUID.randomUUID();

    var created = sessions.createOrResume(course, null, ACTOR);
    assertThat(created.created()).isTrue();
    UUID sid = created.snapshot().session().id();
    assertThat(created.snapshot().session().stage().name()).isEqualTo("SCOPE");
    assertThat(created.snapshot().pending()).isNotNull();
    Ref ref = new Ref(course, sid, ACTOR);

    // La apertura de SCOPE se encola al crear la sesión y cuenta una vez para turn_count.
    drain();
    var afterOpening = sessions.get(course, sid, ACTOR);
    assertThat(afterOpening.pending()).isNull();
    assertThat(afterOpening.session().turnCount()).isEqualTo(1);
    long revision = afterOpening.session().revision();

    // Un mensaje: se encola, el trabajo lo responde y el turno queda SUCCEEDED con la sesión.
    CopilotTurn message = sessions.submitTurn(ref,
        new TurnCommand(revision, "Quiero que la claridad sea rigurosa", null, UUID.randomUUID()));
    assertThat(message.status()).isEqualTo(CopilotTurnStatus.PENDING);
    drain();
    var answered = sessions.turn(course, sid, message.id(), ACTOR);
    assertThat(answered.turn().status()).isEqualTo(CopilotTurnStatus.SUCCEEDED);
    assertThat(answered.session()).isNotNull();
    assertThat(answered.session().session().turnCount()).isEqualTo(2);
    revision = answered.session().session().revision();

    // Edición manual sin modelo: no consume el límite y suma revisión.
    ArrayNode patch = mapper.createArrayNode();
    patch.addObject().put("op", "upsert_dimension").put("key", "claridad").put("name", "Claridad")
        .put("weight", 60).put("description", "Explica con claridad lo que hace.");
    patch.addObject().put("op", "upsert_dimension").put("key", "autonomia").put("name", "Autonomía")
        .put("weight", 40).put("description", "Trabaja por su cuenta.");
    patch.addObject().put("op", "set_skills_decision").put("use_skills", false);
    var edited = sessions.patchDraft(ref, new DraftCommand(revision, patch, UUID.randomUUID()));
    assertThat(edited.session().turnCount()).isEqualTo(2);
    assertThat(edited.session().revision()).isEqualTo(revision + 1);
    revision = edited.session().revision();

    // Los niveles bajo, medio y alto de cada dimensión son obligatorios para salir de CRITERIA. Van en un
    // parche aparte: set_levels valida la clave contra las dimensiones ya guardadas del borrador.
    ArrayNode levelsPatch = mapper.createArrayNode();
    for (String key : List.of("claridad", "autonomia")) {
      var levels = levelsPatch.addObject().put("op", "set_levels").put("key", key);
      for (String level : List.of("low", "medium", "high")) {
        levels.putObject(level).put("behavior", "Conducta " + level).put("example", "Ejemplo " + level);
      }
    }
    revision = sessions.patchDraft(ref, new DraftCommand(revision, levelsPatch, UUID.randomUUID()))
        .session().revision();

    // Etapas: SCOPE → FOCUS → CRITERIA → SKILLS → CASES (cada avance encola apertura y cuenta en turn_count).
    int expectedTurns = 2;
    for (String stage : List.of("FOCUS", "CRITERIA", "SKILLS", "CASES")) {
      var moved = sessions.changeStage(ref, stage, revision);
      assertThat(moved.session().stage().name()).isEqualTo(stage);
      assertThat(moved.pending()).isNotNull();
      drain();
      expectedTurns++;
      var afterStage = sessions.get(course, sid, ACTOR);
      assertThat(afterStage.session().turnCount()).isEqualTo(expectedTurns);
      revision = afterStage.session().revision();
    }
    // Volver atrás no encola apertura ni suma turn_count.
    var back = sessions.changeStage(ref, "SKILLS", revision);
    assertThat(back.pending()).isNull();
    assertThat(back.session().turnCount()).isEqualTo(expectedTurns);
    revision = back.session().revision();
    var forwardAgain = sessions.changeStage(ref, "CASES", revision);
    assertThat(forwardAgain.pending()).isNotNull();
    drain();
    expectedTurns++;
    revision = sessions.get(course, sid, ACTOR).session().revision();
    final long doneRevision = revision;
    assertThatThrownBy(() -> sessions.changeStage(ref, "DONE", doneRevision))
        .isInstanceOf(CopilotException.Validation.class);

    // Ruta 8: pedir tres casos por puntaje objetivo; la cola los escribe.
    CopilotSession inCases = sessions.owned(course, sid, ACTOR);
    CopilotTurn generate = cases.generate(inCases, revision, List.of(target(80, 30), target(20, 90), target(50, 50)),
        ACTOR, UUID.randomUUID());
    drain();
    assertThat(sessions.turn(course, sid, generate.id(), ACTOR).turn().status())
        .isEqualTo(CopilotTurnStatus.SUCCEEDED);
    CopilotSession generated = store.find(TestOrganization.ID, course, sid).orElseThrow();
    assertThat(generated.bundleDraft().get("golden_cases")).hasSize(3);
    revision = generated.revision();

    // Anotar la nota de un caso a mano: solo el docente lo hace; el caso queda a revisar.
    ArrayNode note = mapper.createArrayNode();
    note.addObject().put("op", "set_case_note").put("case", 0).put("key", "claridad").put("score", 70);
    var noted = sessions.patchDraft(ref, new DraftCommand(revision, note, UUID.randomUUID()));
    assertThat(CopilotDraftJson.metaOf(noted.session().draftMeta()).caseStatus().get(0).status())
        .isEqualTo(CopilotDraftMeta.ReviewStatus.TO_REVIEW);
    assertThat(noted.session().bundleDraft().at("/golden_cases/0/reference_scores/claridad").asInt()).isEqualTo(70);
    revision = noted.session().revision();

    // Ruta 9: ensayar todos; el resultado va al estado de cada caso y la referencia no cambia.
    JsonNode goldenBeforeRehearsal = noted.session().bundleDraft().get("golden_cases");
    CopilotSession beforeRehearsal = sessions.owned(course, sid, ACTOR);
    CopilotTurn rehearse = cases.rehearse(beforeRehearsal, revision, null, ACTOR, UUID.randomUUID());
    drain();
    assertThat(sessions.turn(course, sid, rehearse.id(), ACTOR).turn().status())
        .isEqualTo(CopilotTurnStatus.SUCCEEDED);
    CopilotSession rehearsed = store.find(TestOrganization.ID, course, sid).orElseThrow();
    for (var status : CopilotDraftJson.metaOf(rehearsed.draftMeta()).caseStatus()) {
      assertThat(status.rehearsal()).isEqualTo(CopilotDraftMeta.RehearsalState.DONE);
      assertThat(status.rehearsalScores()).isNotNull();
    }
    assertThat(rehearsed.bundleDraft().get("golden_cases")).isEqualTo(goldenBeforeRehearsal);
    // Solo los turnos con modelo consumen el límite (mensajes y aperturas de etapa).
    assertThat(rehearsed.turnCount()).isEqualTo(expectedTurns);

    // Abandonar: la sesión se borra y ya no se puede leer.
    sessions.abandon(course, sid, ACTOR);
    assertThatThrownBy(() -> sessions.get(course, sid, ACTOR)).isInstanceOf(CopilotException.NotFound.class);
  }

  @Test
  void laMismaClaveDeUnMensajeDevuelveElMismoTurnoSinOtroTrabajo() {
    UUID course = UUID.randomUUID();
    UUID sid = sessions.createOrResume(course, null, ACTOR).snapshot().session().id();
    drain();
    long revision = sessions.get(course, sid, ACTOR).session().revision();
    Ref ref = new Ref(course, sid, ACTOR);
    UUID key = UUID.randomUUID();

    CopilotTurn first = sessions.submitTurn(ref, new TurnCommand(revision, "Hola", null, key));
    CopilotTurn second = sessions.submitTurn(ref, new TurnCommand(revision, "Hola", null, key));

    assertThat(second.id()).isEqualTo(first.id());
    assertThat(second.jobId()).isEqualTo(first.jobId());
  }

  private void drain() {
    while (runner.runNext()) {
      // Corre lo encolado por este test.
    }
  }

  private static Map<String, Integer> target(int claridad, int autonomia) {
    return Map.of("claridad", claridad, "autonomia", autonomia);
  }
}
