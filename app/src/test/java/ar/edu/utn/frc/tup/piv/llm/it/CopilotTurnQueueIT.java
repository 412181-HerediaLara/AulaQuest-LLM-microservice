package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseCalibrationPermissionPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.AuthoringJobRunner;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.EvaluatorAuthoringService;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn.CopilotDraftJson;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJob;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotAuthor;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotSession;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotStage;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurn;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurnKind;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurnStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta;
import ar.edu.utn.frc.tup.piv.llm.provider.fake.FakeProviderAdapter;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.ObjectMapper;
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
 * Un turno del copiloto de punta a punta contra Postgres real: la sesión y el turno del docente, el encolado por el
 * servicio de autoría, el worker que lo toma y el modelo fake de la función CALIBRATION_COPILOT. El turno termina
 * SUCCEEDED, aparece la respuesta del copiloto y el borrador cambia.
 */
@Import(TestCourseOwnershipConfiguration.class)
class CopilotTurnQueueIT extends AbstractIntegrationIT {

  private static final Instant NOW = Instant.parse("2026-11-16T12:00:00Z");
  private static final CallerIdentity ACTOR =
      new CallerIdentity("bff", TEACHER, "req-copiloto", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");

  @Autowired private AuthoringJobRunner runner;
  @Autowired private EvaluatorAuthoringService queue;
  @Autowired private CopilotSessionStore store;
  @Autowired private ObjectMapper mapper;
  @MockitoBean CourseCalibrationPermissionPort calibrationPermissions;

  @BeforeEach
  void model() {
    seedFakeFunctionAssignment("calibration_copilot", FakeProviderAdapter.CALIBRATION_COPILOT_MODEL_ID);
    lenient().when(calibrationPermissions.permissionOf(any())).thenReturn(CalibrationPermission.ALLOWED);
  }

  /** La asignación se siembra con commit en la base compartida: se quita al terminar para no afectar otros IT. */
  @AfterEach
  void removeCalibrationCopilotAssignment() {
    jdbc.update("delete from llm.function_model_config where organization_id = ? and function = 'calibration_copilot'",
        TestOrganization.ID);
  }

  @Test
  void aQueuedTurnIsAnsweredByTheWorkerAndTheDraftChanges() throws Exception {
    UUID course = UUID.randomUUID();
    UUID org = TestOrganization.ID;
    UUID owner = TEACHER;
    CopilotSession session = store.createOrGetActive(new CopilotSession(UUID.randomUUID(), org, course, null, owner,
        CopilotStage.FOCUS, mapper.createObjectNode().put("schema_version", 2),
        CopilotDraftJson.toJson(CopilotDraftMeta.empty(), null, List.of()), 0, 0, NOW, NOW,
        NOW.plusSeconds(86_400))).session();
    CopilotTurn turn = store.addTeacherTurn(org, course, session.id(), new CopilotTurn(UUID.randomUUID(), session.id(),
        org, course, 0, CopilotAuthor.TEACHER, CopilotTurnKind.MESSAGE, "Quiero que la claridad sea rigurosa", null,
        null, null, CopilotTurnStatus.PENDING, null, null, null, null, null, null, NOW, NOW))
        .orElseThrow().turn();

    var job = queue.submit(new EvaluatorAuthoringService.Submission(course, AuthoringJobKind.COPILOT_TURN,
        Map.of("session_id", session.id().toString(), "turn_id", turn.id().toString()), null,
        AiCallDomain.CALIBRATION_COPILOT), ACTOR);
    assertThat(job.kind()).isEqualTo(AuthoringJobKind.COPILOT_TURN);

    while (runner.runNext()) {
      // Corre lo encolado por este test y por los demás del mismo contexto.
    }

    AuthoringJob finished = queue.find(course, AuthoringJobKind.COPILOT_TURN, job.id()).orElseThrow();
    assertThat(finished.status()).isEqualTo(AuthoringJobStatus.COMPLETED);
    assertThat(mapper.readTree(finished.payload().result()).path("status").asText()).isEqualTo("SUCCEEDED");

    var answered = store.findTurn(org, course, session.id(), turn.id()).orElseThrow();
    assertThat(answered.status()).isEqualTo(CopilotTurnStatus.SUCCEEDED);
    var recent = store.recentTurns(org, course, session.id(), 5);
    var reply = recent.get(recent.size() - 1);
    assertThat(reply.author()).isEqualTo(CopilotAuthor.COPILOT);
    assertThat(reply.text()).isEqualTo("Dejé las instrucciones como las pediste.");
    assertThat(reply.quickOptions().get(0).asText()).isEqualTo("Seguir con los criterios");

    var changed = store.find(org, course, session.id()).orElseThrow();
    assertThat(changed.revision()).isEqualTo(1);
    assertThat(changed.turnCount()).isEqualTo(1);
    assertThat(changed.bundleDraft().path("teacher_prompt").asText()).isEqualTo("Evaluá con rigor la claridad.");
  }
}
