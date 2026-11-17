package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.copilot.CopilotRequests;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotException;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotHandoffService;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotSessionService;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotSessionService.Resumed;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotSessionService.SessionSnapshot;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotSessionService.TurnSnapshot;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases.CopilotCaseService;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn.CopilotDraftJson;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleViolation;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidRubricBundleException;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotAuthor;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotSession;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotStage;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurn;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurnKind;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurnStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

/** Las operaciones del copiloto: estado HTTP por operación, cabeceras obligatorias y la delegación a los casos de uso. */
class CalibrationCopilotControllerTest {

  private static final UUID COURSE = UUID.fromString("00000000-0000-4000-8000-0000000000c0");
  private static final UUID SESSION = UUID.fromString("00000000-0000-4000-8000-0000000000e0");
  private static final UUID TURN = UUID.fromString("00000000-0000-4000-8000-0000000000a1");
  private static final UUID KEY = UUID.fromString("00000000-0000-4000-8000-00000000000a");
  private static final Instant NOW = Instant.parse("2026-11-16T12:00:00Z");
  private static final CallerIdentity ACTOR = new CallerIdentity("bff", UUID.randomUUID(), "req-ctl", null, true);

  private final ObjectMapper mapper = new ObjectMapper();
  private final CopilotSessionService sessions = mock(CopilotSessionService.class);
  private final CopilotCaseService cases = mock(CopilotCaseService.class);
  private final CopilotHandoffService handoffs = mock(CopilotHandoffService.class);
  private final GoldenSetAuthorization auth = mock(GoldenSetAuthorization.class);
  private final CourseAuthorization courses = mock(CourseAuthorization.class);
  private final CalibrationCopilotController controller =
      new CalibrationCopilotController(sessions, cases, handoffs, auth, courses);

  private CopilotSession session;

  @BeforeEach
  void setUp() {
    when(auth.requirePermittedUser()).thenReturn(ACTOR);
    session = new CopilotSession(SESSION, UUID.randomUUID(), COURSE, null, ACTOR.delegatedUserId(), CopilotStage.FOCUS,
        bundle(), CopilotDraftJson.toJson(CopilotDraftMeta.empty(), null, List.of()), 2, 1, NOW, NOW,
        NOW.plusSeconds(86_400));
  }

  @Test
  void crearLaSesionDaSeisCientoUnoSiEsNuevaYDosCientosSiYaHabiaUna() {
    when(sessions.createOrResume(eq(COURSE), any(), eq(ACTOR)))
        .thenReturn(new Resumed(new SessionSnapshot(session, List.of(), null), true))
        .thenReturn(new Resumed(new SessionSnapshot(session, List.of(), null), false));

    var created = controller.createSession(COURSE, null);
    var existing = controller.createSession(COURSE, new CopilotRequests.CreateSession(null));

    assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    assertThat(existing.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(created.getBody().stage()).isEqualTo("FOCUS");
    assertThat(created.getBody().turnLimit()).isEqualTo(40);
    verify(courses, org.mockito.Mockito.times(2)).requireCourseMutation(COURSE, ACTOR);
  }

  @Test
  void mandarUnTurnoDaCeroDosDosYPideLaClaveObligatoria() {
    CopilotTurn turn = turn(CopilotTurnStatus.PENDING, null);
    when(sessions.submitTurn(new CopilotSessionService.Ref(COURSE, SESSION, ACTOR),
        new CopilotSessionService.TurnCommand(2L, "Hola", null, KEY)))
        .thenReturn(turn);

    var response = controller.submitTurn(COURSE, SESSION, KEY.toString(), new CopilotRequests.Turn("Hola", 2L, null));

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
    assertThat(response.getBody().status()).isEqualTo("PENDING");
    assertThat(response.getBody().author()).isEqualTo("TEACHER");
    assertThatThrownBy(() -> controller.submitTurn(COURSE, SESSION, null,
        new CopilotRequests.Turn("Hola", 2L, null)))
        .isInstanceOfSatisfying(CopilotException.Validation.class,
            e -> assertThat(e.errors()).containsExactly(new CopilotException.Violation("Idempotency-Key", "REQUIRED")));
    assertThatThrownBy(() -> controller.submitTurn(COURSE, SESSION, "no-es-uuid",
        new CopilotRequests.Turn("Hola", 2L, null)))
        .isInstanceOfSatisfying(CopilotException.Validation.class,
            e -> assertThat(e.errors()).containsExactly(new CopilotException.Violation("Idempotency-Key", "INVALID_VALUE")));
    verify(courses, org.mockito.Mockito.times(3)).requireCourseMutation(COURSE, ACTOR);
  }

  @Test
  void unTurnoPendienteNoTraeLaSesionYUnoFallidoSiSinErrorInterno() {
    CopilotTurn pending = turn(CopilotTurnStatus.PENDING, null);
    when(sessions.turn(COURSE, SESSION, TURN, ACTOR)).thenReturn(new TurnSnapshot(pending, null));

    var waiting = controller.turn(COURSE, SESSION, TURN);

    assertThat(waiting.session()).isNull();
    assertThat(waiting.turn().status()).isEqualTo("PENDING");

    CopilotTurn failed = turn(CopilotTurnStatus.FAILED, null);
    when(sessions.turn(COURSE, SESSION, TURN, ACTOR)).thenReturn(new TurnSnapshot(failed,
        new SessionSnapshot(session, List.of(failed), null)));

    var broken = controller.turn(COURSE, SESSION, TURN);

    assertThat(broken.turn().status()).isEqualTo("FAILED");
    assertThat(broken.session()).isNotNull();
    assertThat(broken.session().turns()).hasSize(1);
  }

  @Test
  void laEdicionManualDevuelveLaSesionYExigeLaClave() {
    when(sessions.patchDraft(any(CopilotSessionService.Ref.class),
        any(CopilotSessionService.DraftCommand.class)))
        .thenReturn(new SessionSnapshot(session, List.of(), null));
    ArrayNode patch = mapper.createArrayNode();
    patch.addObject().put("op", "set_skills_decision").put("use_skills", false);

    var response = controller.patchDraft(COURSE, SESSION, KEY.toString(), new CopilotRequests.Draft(2L, patch));

    assertThat(response.stage()).isEqualTo("FOCUS");
    assertThatThrownBy(() -> controller.patchDraft(COURSE, SESSION, null, new CopilotRequests.Draft(2L, patch)))
        .isInstanceOf(CopilotException.Validation.class);
  }

  @Test
  void cambiarDeEtapaDevuelveLaSesionNueva() {
    when(sessions.changeStage(new CopilotSessionService.Ref(COURSE, SESSION, ACTOR), "CRITERIA", 2L))
        .thenReturn(new SessionSnapshot(session, List.of(), null));

    var response = controller.changeStage(COURSE, SESSION, new CopilotRequests.Stage("CRITERIA", 2L));

    assertThat(response.revision()).isEqualTo(2L);
    verify(sessions).changeStage(new CopilotSessionService.Ref(COURSE, SESSION, ACTOR), "CRITERIA", 2L);
  }

  @Test
  void pedirCasosMandaLosObjetivosAlCasoDeUsoConLaClave() {
    when(sessions.owned(COURSE, SESSION, ACTOR)).thenReturn(session);
    CopilotTurn turn = turn(CopilotTurnStatus.PENDING, null);
    when(cases.generate(eq(session), eq(2L), any(), eq(ACTOR), eq(KEY))).thenReturn(turn);
    var body = new CopilotRequests.Cases(2L, List.of(new CopilotRequests.CaseTargets(Map.of("claridad", 80))));

    var response = controller.generateCases(COURSE, SESSION, KEY.toString(), body);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
    verify(cases).generate(eq(session), eq(2L), eq(List.of(Map.of("claridad", 80))), eq(ACTOR), eq(KEY));
  }

  @Test
  void elAccepted202DeCasosYEnsayoLlevaFaseYProgresoInicial() {
    when(sessions.owned(COURSE, SESSION, ACTOR)).thenReturn(session);
    var progress = new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode().put("current", 0).put("total", 2);
    when(cases.generate(eq(session), eq(2L), any(), eq(ACTOR), eq(KEY)))
        .thenReturn(withPhase("GENERATING_CASE", progress));
    when(cases.rehearse(eq(session), eq(2L), eq(null), eq(ACTOR), eq(KEY)))
        .thenReturn(withPhase("REHEARSING_CASE", progress));
    var body = new CopilotRequests.Cases(2L, List.of(new CopilotRequests.CaseTargets(Map.of("claridad", 80))));

    var generated = controller.generateCases(COURSE, SESSION, KEY.toString(), body).getBody();
    var rehearsed = controller.rehearseAll(COURSE, SESSION, KEY.toString(), new CopilotRequests.Rehearse(2L)).getBody();

    assertThat(generated.phase()).isEqualTo("GENERATING_CASE");
    assertThat(generated.progress().path("current").asInt()).isZero();
    assertThat(generated.progress().path("total").asInt()).isEqualTo(2);
    assertThat(rehearsed.phase()).isEqualTo("REHEARSING_CASE");
    assertThat(rehearsed.progress().path("total").asInt()).isEqualTo(2);
  }

  @Test
  void ensayarUnCasoOTodosPasaElIndiceONulo() {
    when(sessions.owned(COURSE, SESSION, ACTOR)).thenReturn(session);
    when(cases.rehearse(eq(session), eq(2L), eq(3), eq(ACTOR), eq(KEY))).thenReturn(turn(CopilotTurnStatus.PENDING, null));
    when(cases.rehearse(eq(session), eq(2L), eq(null), eq(ACTOR), eq(KEY))).thenReturn(turn(CopilotTurnStatus.PENDING, null));

    assertThat(controller.rehearseCase(COURSE, SESSION, 3, KEY.toString(), new CopilotRequests.Rehearse(2L))
        .getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
    assertThat(controller.rehearseAll(COURSE, SESSION, KEY.toString(), new CopilotRequests.Rehearse(2L))
        .getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
  }

  @Test
  void laRevisionEsObligatoriaEnCasosYEnsayo() {
    when(sessions.owned(COURSE, SESSION, ACTOR)).thenReturn(session);

    assertThatThrownBy(() -> controller.generateCases(COURSE, SESSION, KEY.toString(),
        new CopilotRequests.Cases(null, List.of())))
        .isInstanceOfSatisfying(CopilotException.Validation.class,
            e -> assertThat(e.errors()).containsExactly(new CopilotException.Violation("revision", "REQUIRED")));
    verify(cases, never()).generate(any(), eq(0L), any(), any(), any());
  }

  @Test
  void laEntregaDaDoscientosConElIdDelBorradorDeCalibracion() {
    UUID draft = UUID.fromString("00000000-0000-4000-8000-0000000000d1");
    when(handoffs.handoff(COURSE, SESSION, 7L, ACTOR)).thenReturn(draft);

    var response = controller.handoff(COURSE, SESSION, new CopilotRequests.Handoff(7L));

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(response.getBody().calibrationDraftId()).isEqualTo(draft);
    verify(courses).requireCourseMutation(COURSE, ACTOR);
  }

  @Test
  void siElServicioDeCalibracionRechazaElBundleLaEntregaDaVeintidosMilYLasRutas() {
    when(handoffs.handoff(COURSE, SESSION, 7L, ACTOR)).thenThrow(new InvalidRubricBundleException(
        InvalidRubricBundleException.INVALID, List.of(new BundleViolation("/dimensions", "REQUIRED", "Falta"))));

    assertThatThrownBy(() -> controller.handoff(COURSE, SESSION, new CopilotRequests.Handoff(7L)))
        .isInstanceOfSatisfying(CodedException.class, e -> {
          assertThat(e.code()).isEqualTo("RUBRIC_BUNDLE_INVALID");
          assertThat(e.errors()).hasSize(1);
          assertThat(LlmErrorCode.from(e.code()).orElseThrow().status()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        });
  }

  @Test
  void lasFallasDeLaEntregaDelCopilotoSalenTalCual() {
    when(handoffs.handoff(COURSE, SESSION, 7L, ACTOR))
        .thenThrow(new CopilotException.Conflict("COPILOT_HANDOFF_UNAVAILABLE", "desafío"));

    assertThatThrownBy(() -> controller.handoff(COURSE, SESSION, new CopilotRequests.Handoff(7L)))
        .isInstanceOf(CopilotException.Conflict.class);
  }

  @Test
  void abandonarBorraLaSesion() {
    assertThat(controller.abandon(COURSE, SESSION).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
    verify(sessions).abandon(COURSE, SESSION, ACTOR);
  }

  @Test
  void laSesionActivaSinSesionDaNotFound() {
    when(sessions.active(COURSE, null, ACTOR)).thenThrow(new CopilotException.NotFound("COPILOT_SESSION_NOT_FOUND",
        "sin sesión"));

    assertThatThrownBy(() -> controller.activeSession(COURSE, null))
        .isInstanceOfSatisfying(CopilotException.NotFound.class,
            e -> assertThat(e.code()).isEqualTo("COPILOT_SESSION_NOT_FOUND"));
  }

  @Test
  void laSesionAjenaNoSeLeeNiSeAbandona() {
    when(sessions.get(COURSE, SESSION, ACTOR)).thenThrow(new CopilotException.NotFound("COPILOT_SESSION_NOT_FOUND",
        "ajena"));

    assertThatThrownBy(() -> controller.session(COURSE, SESSION))
        .isInstanceOf(CopilotException.NotFound.class);
  }

  private com.fasterxml.jackson.databind.node.ObjectNode bundle() {
    return mapper.createObjectNode().put("schema_version", 2).put("kind", "COURSE");
  }

  private CopilotTurn turn(CopilotTurnStatus status, String error) {
    return new CopilotTurn(TURN, SESSION, UUID.randomUUID(), COURSE, 1, CopilotAuthor.TEACHER, CopilotTurnKind.MESSAGE,
        "Hola", null, null, null, status, error, null, null, null, null, KEY.toString(), NOW, NOW);
  }

  private CopilotTurn withPhase(String phase, com.fasterxml.jackson.databind.JsonNode progress) {
    return new CopilotTurn(TURN, SESSION, UUID.randomUUID(), COURSE, 1, CopilotAuthor.TEACHER,
        CopilotTurnKind.GENERATE_CASES, null, null, null, null, CopilotTurnStatus.PENDING, null, phase, progress,
        null, null, KEY.toString(), NOW, NOW);
  }
}
