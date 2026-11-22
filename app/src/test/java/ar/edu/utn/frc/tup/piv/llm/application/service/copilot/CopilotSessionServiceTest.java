package ar.edu.utn.frc.tup.piv.llm.application.service.copilot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.EvaluatorAuthoringService;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.EvaluatorAuthoringService.Submission;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.context.CopilotSkillCatalog;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotInheritedRubric;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotSkillRules;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotException.Conflict;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotException.Expired;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotException.NotFound;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotException.TurnLimit;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotException.Validation;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotException.Violation;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.context.CopilotSkillCatalog;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotSkillRules;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotSessionService.DraftCommand;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotSessionService.Ref;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotSessionService.TurnCommand;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn.CopilotDraftJson;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationDependencyUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseCohortNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJob;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotAuthor;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotSession;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotStage;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurn;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurnKind;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurnStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * Validaciones con su código, idempotencia, re-encolado, edición manual,
 * etapas y handoff, con el store y la cola en fakes.
 */
class CopilotSessionServiceTest {

  private static final UUID ORG = UUID.fromString("00000000-0000-4000-8000-0000000000a0");
  private static final UUID COURSE = UUID.fromString("00000000-0000-4000-8000-0000000000c0");
  private static final UUID SESSION = UUID.fromString("00000000-0000-4000-8000-0000000000e0");
  private static final UUID TEACHER = UUID.fromString("00000000-0000-4000-8000-0000000000d0");
  private static final UUID OTHER = UUID.fromString("00000000-0000-4000-8000-0000000000f0");
  private static final UUID KEY = UUID.fromString("00000000-0000-4000-8000-00000000000a");
  private static final Instant NOW = Instant.parse("2026-11-16T12:00:00Z");
  private static final CallerIdentity ACTOR = new CallerIdentity("bff", TEACHER, "req-sesion", null);

  private final ObjectMapper mapper = new ObjectMapper();
  private final CopilotSessionStore store = mock(CopilotSessionStore.class);
  private final EvaluatorAuthoringService queue = mock(EvaluatorAuthoringService.class);
  private final CourseAiGuard guard = mock(CourseAiGuard.class);
  private final AuthoringJob job = mock(AuthoringJob.class);
  private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
  private final CopilotSkillCatalog skillCatalog = mock(CopilotSkillCatalog.class);
  private final CopilotCourseRubric courseRubric = mock(CopilotCourseRubric.class);
  private final CopilotSessionService service = new CopilotSessionService(store, queue, guard, clock,
      skillCatalog, courseRubric);

  private OrganizationScopeContext.Binding binding;

  @BeforeEach
  void setUp() {
    binding = new OrganizationScopeContext().bindOrganization(ORG);
    when(skillCatalog.rulesFor(any())).thenReturn(CopilotSkillRules.NONE);
    when(courseRubric.inheritable(any())).thenReturn(CopilotInheritedRubric.unavailable());
    when(job.id()).thenReturn(UUID.fromString("00000000-0000-4000-8000-0000000000b0"));
    when(queue.submit(any(Submission.class), any(CallerIdentity.class))).thenReturn(job);
    when(store.hasInFlightTurn(SESSION)).thenReturn(false);
    when(store.recentTurns(eq(ORG), eq(COURSE), eq(SESSION), anyInt())).thenReturn(List.of());
  }

  @AfterEach
  void tearDown() {
    binding.close();
  }

  @Test
  void creaLaSesionDelCursoConBundleDeCursoYEtapaScope() {
    when(store.createOrGetActive(any(CopilotSession.class))).thenAnswer(call ->
        new CopilotSessionStore.Creation(call.getArgument(0), true));

    var resumed = service.createOrResume(COURSE, null, ACTOR);

    assertThat(resumed.created()).isTrue();
    var captor = ArgumentCaptor.forClass(CopilotSession.class);
    verify(store).createOrGetActive(captor.capture());
    CopilotSession created = captor.getValue();
    assertThat(created.stage()).isEqualTo(CopilotStage.SCOPE);
    assertThat(created.revision()).isZero();
    assertThat(created.ownerUserId()).isEqualTo(TEACHER);
    assertThat(created.expiresAt()).isEqualTo(NOW.plusSeconds(30L * 24 * 3600));
    assertThat(created.bundleDraft().path("schema_version").asInt()).isEqualTo(2);
    assertThat(created.bundleDraft().path("kind").asText()).isEqualTo("COURSE");
    assertThat(created.bundleDraft().has("challenge_id")).isFalse();
    verify(guard).requireCalibration(COURSE, AiCallDomain.CALIBRATION_COPILOT);
  }

  @Test
  void conDesafioElBundleEsDeDesafioYGuardaElIdentificador() {
    UUID challenge = UUID.randomUUID();
    when(store.createOrGetActive(any(CopilotSession.class))).thenAnswer(call ->
        new CopilotSessionStore.Creation(call.getArgument(0), true));

    service.createOrResume(COURSE, challenge, ACTOR);

    var captor = ArgumentCaptor.forClass(CopilotSession.class);
    verify(store).createOrGetActive(captor.capture());
    assertThat(captor.getValue().challengeId()).isEqualTo(challenge);
    assertThat(captor.getValue().bundleDraft().path("kind").asText()).isEqualTo("CHALLENGE");
    assertThat(captor.getValue().bundleDraft().path("challenge_id").asText()).isEqualTo(challenge.toString());
  }

  @Test
  void siYaHayUnaActivaLaDevuelveSinCrearOtra() {
    CopilotSession existing = session(CopilotStage.FOCUS, 3, 2, bundle(true), meta(false));
    when(store.createOrGetActive(any(CopilotSession.class))).thenReturn(
        new CopilotSessionStore.Creation(existing, false));

    var resumed = service.createOrResume(COURSE, null, ACTOR);

    assertThat(resumed.created()).isFalse();
    assertThat(resumed.snapshot().session().id()).isEqualTo(SESSION);
  }

  @Test
  void unaActivaVencidaDaExpired() {
    CopilotSession expired = withExpiry(session(CopilotStage.FOCUS, 3, 2, bundle(true), meta(false)),
        NOW.minusSeconds(1));
    when(store.createOrGetActive(any(CopilotSession.class))).thenReturn(
        new CopilotSessionStore.Creation(expired, false));

    assertThatThrownBy(() -> service.createOrResume(COURSE, null, ACTOR)).isInstanceOf(Expired.class);
  }

  @Test
  void cursoSinIARechazaAntesDeCrear() {
    doThrow(new CourseAiDisabledException(COURSE, AiCallDomain.CALIBRATION_COPILOT))
        .when(guard).requireCalibration(COURSE, AiCallDomain.CALIBRATION_COPILOT);

    assertThatThrownBy(() -> service.createOrResume(COURSE, null, ACTOR))
        .isInstanceOf(CourseAiDisabledException.class);
    verify(store, never()).createOrGetActive(any());
  }

  @Test
  void sinSesionActivaDaNotFound() {
    when(store.findActive(ORG, TEACHER, COURSE, null)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.active(COURSE, null, ACTOR))
        .isInstanceOfSatisfying(NotFound.class, e -> assertThat(e.code()).isEqualTo("COPILOT_SESSION_NOT_FOUND"));
  }

  @Test
  void unaSesionAjenaSeTrataComoInexistente() {
    CopilotSession foreign = session(CopilotStage.FOCUS, 0, 0, bundle(true), meta(false));
    stubSession(withOwner(foreign, OTHER));

    assertThatThrownBy(() -> service.get(COURSE, SESSION, ACTOR))
        .isInstanceOfSatisfying(NotFound.class, e -> assertThat(e.code()).isEqualTo("COPILOT_SESSION_NOT_FOUND"));
  }

  @Test
  void elTurnoSinClaveEsValidacion() {
    stubSession(session(CopilotStage.FOCUS, 0, 0, bundle(true), meta(false)));

    assertThatThrownBy(() -> service.submitTurn(ref(), turn(0L, "Hola", null, null)))
        .isInstanceOfSatisfying(Validation.class, e -> assertThat(e.errors())
            .containsExactly(new Violation("Idempotency-Key", "REQUIRED")));
    verify(queue, never()).submit(any(), any());
  }

  @Test
  void unTextoVacioOSuperiorA2000EsValidacionConSuCodigo() {
    stubSession(session(CopilotStage.FOCUS, 0, 0, bundle(true), meta(false)));

    assertThatThrownBy(() -> service.submitTurn(ref(), turn(0L, "   ", null, KEY)))
        .isInstanceOfSatisfying(Validation.class, e -> assertThat(e.errors())
            .containsExactly(new Violation("text", "REQUIRED")));
    assertThatThrownBy(() -> service.submitTurn(ref(), turn(0L, "x".repeat(2001), null, KEY)))
        .isInstanceOfSatisfying(Validation.class, e -> assertThat(e.errors())
            .containsExactly(new Violation("text", "TOO_LONG")));
    verify(queue, never()).submit(any(), any());
  }

  @Test
  void unFocoMalFormadoEsValidacion() {
    stubSession(session(CopilotStage.FOCUS, 0, 0, bundle(true), meta(false)));

    assertThatThrownBy(() -> service.submitTurn(ref(), turn(0L, "Hola", "dimensions[claridad", KEY)))
        .isInstanceOfSatisfying(Validation.class, e -> assertThat(e.errors())
            .containsExactly(new Violation("focus", "FOCUS_INVALID")));
  }

  @Test
  void unaSesionVencidaNoAceptaTurnos() {
    stubSession(withExpiry(session(CopilotStage.FOCUS, 0, 0, bundle(true), meta(false)), NOW.minusSeconds(1)));

    assertThatThrownBy(() -> service.submitTurn(ref(), turn(0L, "Hola", null, KEY)))
        .isInstanceOf(Expired.class);
  }

  @Test
  void sinIAElCursoRechazaAntesDeEncolar() {
    stubSession(session(CopilotStage.FOCUS, 0, 0, bundle(true), meta(false)));
    doThrow(new CourseAiDisabledException(COURSE, AiCallDomain.CALIBRATION_COPILOT))
        .when(guard).requireCalibration(COURSE, AiCallDomain.CALIBRATION_COPILOT);

    assertThatThrownBy(() -> service.submitTurn(ref(), turn(0L, "Hola", null, KEY)))
        .isInstanceOf(CourseAiDisabledException.class);
    verify(queue, never()).submit(any(), any());
  }

  @Test
  void conUnTurnoEnCursoEsConflicto() {
    stubSession(session(CopilotStage.FOCUS, 0, 0, bundle(true), meta(false)));
    when(store.hasInFlightTurn(SESSION)).thenReturn(true);

    assertThatThrownBy(() -> service.submitTurn(ref(), turn(0L, "Hola", null, KEY)))
        .isInstanceOfSatisfying(Conflict.class, e -> assertThat(e.code()).isEqualTo("COPILOT_TURN_IN_PROGRESS"));
  }

  @Test
  void enElLimiteDeMensajesDaTurnLimit() {
    stubSession(session(CopilotStage.FOCUS, 0, 40, bundle(true), meta(false)));

    assertThatThrownBy(() -> service.submitTurn(ref(), turn(0L, "Hola", null, KEY)))
        .isInstanceOfSatisfying(TurnLimit.class,
            e -> assertThat(e.code()).isEqualTo("COPILOT_TURN_LIMIT_REACHED"));
  }

  @Test
  void conRevisionViejaDaConflictoConLaRevisionVigente() {
    stubSession(session(CopilotStage.FOCUS, 7, 0, bundle(true), meta(false)));

    assertThatThrownBy(() -> service.submitTurn(ref(), turn(6L, "Hola", null, KEY)))
        .isInstanceOfSatisfying(Conflict.class, e -> {
          assertThat(e.code()).isEqualTo("COPILOT_REVISION_CONFLICT");
          assertThat(e.currentRevision()).isEqualTo(7L);
        });
  }

  @Test
  void encolaYGuardaElTurnoPendienteConElTextoYElFoco() {
    stubSession(session(CopilotStage.FOCUS, 0, 0, bundle(true), meta(false)));
    when(store.findTurn(eq(ORG), eq(COURSE), eq(SESSION), any(UUID.class))).thenReturn(Optional.empty());
    when(store.addTeacherTurn(eq(ORG), eq(COURSE), eq(SESSION), any(CopilotTurn.class)))
        .thenAnswer(call -> Optional.of(new CopilotSessionStore.TurnInsert(call.getArgument(3), true)));

    CopilotTurn turn = service.submitTurn(ref(),
        turn(0L, "  Hola  ", "dimensions[claridad].description", KEY));

    assertThat(turn.status()).isEqualTo(CopilotTurnStatus.PENDING);
    assertThat(turn.kind()).isEqualTo(CopilotTurnKind.MESSAGE);
    assertThat(turn.author()).isEqualTo(CopilotAuthor.TEACHER);
    assertThat(turn.text()).isEqualTo("Hola");
    assertThat(turn.focus()).isEqualTo("dimensions[claridad].description");
    assertThat(turn.jobId()).isEqualTo(job.id());
    verify(store).attachJob(turn.id(), job.id());
    assertThat(turn.idempotencyKey()).isEqualTo(KEY.toString());
    var submission = ArgumentCaptor.forClass(Submission.class);
    verify(queue).submit(submission.capture(), eq(ACTOR));
    assertThat(submission.getValue().input()).isEqualTo(Map.of("session_id", SESSION.toString(), "turn_id",
        turn.id().toString()));
    assertThat(submission.getValue().domain()).isEqualTo(AiCallDomain.CALIBRATION_COPILOT);
  }

  @Test
  void laMismaClaveDevuelveElMismoTurnoSinEncolarOtro() {
    stubSession(session(CopilotStage.FOCUS, 0, 0, bundle(true), meta(false)));
    CopilotTurn done = turn(CopilotTurnStatus.SUCCEEDED, null);
    when(store.findTurn(eq(ORG), eq(COURSE), eq(SESSION), any(UUID.class))).thenReturn(Optional.of(done));

    CopilotTurn again = service.submitTurn(ref(), turn(0L, "Hola", null, KEY));

    assertThat(again).isEqualTo(done);
    verify(queue, never()).submit(any(), any());
    verify(store, never()).requeueFailedTurn(any(), any(), any(), any(), any());
  }

  @Test
  void unTurnoFallidoConLaMismaClaveSeReencolaConElMismoId() {
    stubSession(session(CopilotStage.FOCUS, 0, 0, bundle(true), meta(false)));
    CopilotTurn failed = turn(CopilotTurnStatus.FAILED, UUID.randomUUID());
    when(store.findTurn(eq(ORG), eq(COURSE), eq(SESSION), any(UUID.class)))
        .thenReturn(Optional.of(failed), Optional.of(failed));

    CopilotTurn returned = service.submitTurn(ref(), turn(0L, "Hola", null, KEY));

    assertThat(returned.id()).isEqualTo(failed.id());
    verify(queue).submit(any(Submission.class), eq(ACTOR));
    verify(store).requeueFailedTurn(ORG, COURSE, SESSION, failed.id(), job.id());
  }

  @Test
  void elTurnoSinTerminarNoTraeLaSesionYElTerminadoSi() {
    stubSession(session(CopilotStage.FOCUS, 0, 0, bundle(true), meta(false)));
    CopilotTurn pending = turn(CopilotTurnStatus.PENDING, null);
    when(store.findTurn(ORG, COURSE, SESSION, pending.id())).thenReturn(Optional.of(pending));

    assertThat(service.turn(COURSE, SESSION, pending.id(), ACTOR).session()).isNull();

    CopilotTurn done = turn(CopilotTurnStatus.SUCCEEDED, null);
    when(store.findTurn(ORG, COURSE, SESSION, done.id())).thenReturn(Optional.of(done));
    assertThat(service.turn(COURSE, SESSION, done.id(), ACTOR).session()).isNotNull();
  }

  @Test
  void unTurnoInexistenteEsNotFoundDeTurno() {
    stubSession(session(CopilotStage.FOCUS, 0, 0, bundle(true), meta(false)));
    UUID missing = UUID.randomUUID();
    when(store.findTurn(ORG, COURSE, SESSION, missing)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.turn(COURSE, SESSION, missing, ACTOR))
        .isInstanceOfSatisfying(NotFound.class, e -> assertThat(e.code()).isEqualTo("COPILOT_TURN_NOT_FOUND"));
  }

  @Test
  void laEdicionManualSeAplicaComoTurnoManualSinModeloYSinMensajes() {
    stubSession(session(CopilotStage.FOCUS, 4, 5, bundle(true), meta(false)));
    stubApplied();

    service.patchDraft(ref(), draft(4L, upsertClaridad(), KEY));

    var command = applied();
    assertThat(command.expectedRevision()).isEqualTo(4L);
    assertThat(command.stage()).isNull();
    assertThat(command.appended().kind()).isEqualTo(CopilotTurnKind.MANUAL_EDIT);
    assertThat(command.appended().author()).isEqualTo(CopilotAuthor.TEACHER);
    assertThat(command.appended().status()).isEqualTo(CopilotTurnStatus.SUCCEEDED);
    assertThat(command.appended().idempotencyKey()).isEqualTo(KEY.toString());
    assertThat(command.bundleDraft().at("/dimensions/0/name").asText()).isEqualTo("Claridad nueva");
  }

  @Test
  void aceptaUnaPropuestaPendiente() {
    ObjectNode metadata = (ObjectNode) meta(false);
    metadata.withArray("pending_proposals").addObject().put("id", KEY.toString())
        .put("stage", "FOCUS").put("status", "PENDING").set("ops", upsertClaridad());
    stubSession(session(CopilotStage.FOCUS, 0, 0, bundle(true), metadata));
    stubApplied();
    ArrayNode patch = mapper.createArrayNode();
    patch.addObject().put("op", "accept_proposal").put("proposal_id", KEY.toString());
    service.patchDraft(ref(), draft(0L, patch, KEY));
    assertThat(applied().bundleDraft().at("/dimensions/0/name").asText()).isEqualTo("Claridad nueva");
  }

  @Test
  void rechazaUnaPropuestaSinAplicarla() {
    ObjectNode metadata = (ObjectNode) meta(false);
    metadata.withArray("pending_proposals").addObject().put("id", KEY.toString())
        .put("stage", "FOCUS").put("status", "PENDING").set("ops", upsertClaridad());
    stubSession(session(CopilotStage.FOCUS, 0, 0, bundle(true), metadata));
    stubApplied();
    ArrayNode patch = mapper.createArrayNode();
    patch.addObject().put("op", "reject_proposal").put("proposal_id", KEY.toString());
    service.patchDraft(ref(), draft(0L, patch, KEY));
    var saved = applied();
    assertThat(saved.bundleDraft().at("/dimensions/0/name").asText()).isEqualTo("Claridad");
    assertThat(saved.draftMeta().at("/pending_proposals/0/status").asText()).isEqualTo("REJECTED");
  }

  @Test
  void aceptaUnaPropuestaEditada() {
    ObjectNode metadata = (ObjectNode) meta(false);
    metadata.withArray("pending_proposals").addObject().put("id", KEY.toString())
        .put("stage", "FOCUS").put("status", "PENDING").set("ops", upsertClaridad());
    stubSession(session(CopilotStage.FOCUS, 0, 0, bundle(true), metadata));
    stubApplied();
    ArrayNode patch = mapper.createArrayNode();
    ObjectNode accept = patch.addObject().put("op", "accept_proposal").put("proposal_id", KEY.toString());
    accept.putArray("ops").addObject().put("op", "upsert_dimension")
        .put("key", "claridad").put("name", "Editada");
    service.patchDraft(ref(), draft(0L, patch, KEY));
    var saved = applied();
    assertThat(saved.bundleDraft().at("/dimensions/0/name").asText()).isEqualTo("Editada");
    assertThat(saved.draftMeta().at("/pending_proposals/0/status").asText()).isEqualTo("EDITED");
  }

  @Test
  void propuestaEditadaInvalidaNoSeAplica() {
    ObjectNode metadata = (ObjectNode) meta(false);
    metadata.withArray("pending_proposals").addObject().put("id", KEY.toString())
        .put("stage", "FOCUS").put("status", "PENDING").set("ops", upsertClaridad());
    stubSession(session(CopilotStage.FOCUS, 0, 0, bundle(true), metadata));
    ArrayNode patch = mapper.createArrayNode();
    ObjectNode accept = patch.addObject().put("op", "accept_proposal").put("proposal_id", KEY.toString());
    accept.putArray("ops").addObject().put("op", "operacion_invalida");
    assertThatThrownBy(() -> service.patchDraft(ref(), draft(0L, patch, KEY)))
        .isInstanceOf(Validation.class);
    verify(store, never()).applyTurnResult(any());
  }

  @Test
  void propuestaInexistenteDaConflicto() {
    stubSession(session(CopilotStage.FOCUS, 0, 0, bundle(true), meta(false)));
    ArrayNode patch = mapper.createArrayNode();
    patch.addObject().put("op", "accept_proposal").put("proposal_id", KEY.toString());
    assertThatThrownBy(() -> service.patchDraft(ref(), draft(0L, patch, KEY)))
        .isInstanceOfSatisfying(Conflict.class,
            e -> assertThat(e.code()).isEqualTo("COPILOT_PROPOSAL_NOT_PENDING"));
    verify(store, never()).applyTurnResult(any());
  }

  @Test
  void unaSesionDeDesafioArrancaHeredandoLasSkillsDelCurso() {
    UUID challenge = UUID.randomUUID();
    when(store.createOrGetActive(any(CopilotSession.class))).thenAnswer(call ->
        new CopilotSessionStore.Creation(call.getArgument(0), true));
    service.createOrResume(COURSE, challenge, ACTOR);
    service.createOrResume(COURSE, null, ACTOR);

    var captor = ArgumentCaptor.forClass(CopilotSession.class);
    verify(store, org.mockito.Mockito.times(2)).createOrGetActive(captor.capture());
    assertThat(captor.getAllValues().get(0).draftMeta().path("skills_decision").asText()).isEqualTo("INHERIT");
    assertThat(captor.getAllValues().get(1).draftMeta().path("skills_decision").asText()).isEqualTo("PENDING");
  }

  @Test
  void unaSkillFueraDelCatalogoEnLaEdicionManualEsValidacionConLaPosicionDeLaSkill() {
    stubSession(session(CopilotStage.SKILLS, 0, 0, bundle(true), meta(false)));
    when(skillCatalog.rulesFor(TEACHER)).thenReturn(new CopilotSkillRules(java.util.Set.of("tdd"), null));
    ArrayNode patch = mapper.createArrayNode();
    patch.addObject().put("op", "select_skill").put("key", "inventada");

    assertThatThrownBy(() -> service.patchDraft(ref(), draft(0L, patch, KEY)))
        .isInstanceOfSatisfying(Validation.class,
            e -> assertThat(e.errors()).containsExactly(new Violation("skills[0]", "SKILL_KEY_UNAVAILABLE")));
    verify(store, never()).applyTurnResult(any());
  }

  @Test
  void unaSkillEnLineaRechazadaEnLaEdicionManualNoSeAplica() {
    stubSession(session(CopilotStage.SKILLS, 0, 0, bundle(true), meta(false)));
    when(skillCatalog.rulesFor(TEACHER)).thenReturn(new CopilotSkillRules(null,
        (name, markdown) -> java.util.Optional.of("regla")));
    ArrayNode patch = mapper.createArrayNode();
    patch.addObject().put("op", "attach_skill_markdown").put("name", "Pauta").put("markdown", "Usá curl");

    assertThatThrownBy(() -> service.patchDraft(ref(), draft(0L, patch, KEY)))
        .isInstanceOfSatisfying(Validation.class,
            e -> assertThat(e.errors()).containsExactly(new Violation("skills[0]", "SKILL_CONTENT_REJECTED")));
    verify(store, never()).applyTurnResult(any());
  }

  @Test
  void unaSkillDelCatalogoEnLaEdicionManualSeAplica() {
    stubSession(session(CopilotStage.SKILLS, 0, 0, bundle(true), meta(false)));
    stubApplied();
    when(skillCatalog.rulesFor(TEACHER)).thenReturn(new CopilotSkillRules(java.util.Set.of("tdd"), null));
    ArrayNode patch = mapper.createArrayNode();
    patch.addObject().put("op", "select_skill").put("key", "tdd");

    service.patchDraft(ref(), draft(0L, patch, KEY));

    assertThat(applied().bundleDraft().at("/skills/0/key").asText()).isEqualTo("tdd");
  }

  @Test
  void unaOperacionFueraDeLaListaEsValidacionYNoAplicaNada() {
    stubSession(session(CopilotStage.FOCUS, 0, 0, bundle(true), meta(false)));
    ArrayNode patch = mapper.createArrayNode();
    patch.addObject().put("op", "borrar_todo");

    assertThatThrownBy(() -> service.patchDraft(ref(), draft(0L, patch, KEY)))
        .isInstanceOfSatisfying(Validation.class, e -> assertThat(e.errors()).isNotEmpty());
    verify(store, never()).applyTurnResult(any());
  }

  @Test
  void elPedidoDeCasosNoSeHaceConLaEdicionManual() {
    stubSession(session(CopilotStage.CASES, 0, 0, bundle(true), meta(false)));
    ArrayNode patch = mapper.createArrayNode();
    ObjectNode op = patch.addObject().put("op", "request_cases");
    op.putArray("cases").addObject().putObject("targets").put("claridad", 80).put("autonomia", 30);

    assertThatThrownBy(() -> service.patchDraft(ref(), draft(0L, patch, KEY)))
        .isInstanceOfSatisfying(Validation.class,
            e -> assertThat(e.errors()).containsExactly(new Violation("/patch", "NOT_ALLOWED_FOR_AUTHOR")));
    verify(store, never()).applyTurnResult(any());
  }

  @Test
  void conLaMismaClaveDeEdicionNoSeVuelveAAplicar() {
    stubSession(session(CopilotStage.FOCUS, 0, 0, bundle(true), meta(false)));
    when(store.findTurn(eq(ORG), eq(COURSE), eq(SESSION), any(UUID.class)))
        .thenReturn(Optional.of(turn(CopilotTurnStatus.SUCCEEDED, null)));

    var snapshot = service.patchDraft(ref(), draft(0L, upsertClaridad(), KEY));

    assertThat(snapshot.session().id()).isEqualTo(SESSION);
    verify(store, never()).applyTurnResult(any());
  }

  @Test
  void unaEdicionConRevisionVieja() {
    stubSession(session(CopilotStage.FOCUS, 7, 0, bundle(true), meta(false)));

    assertThatThrownBy(() -> service.patchDraft(ref(), draft(2L, upsertClaridad(), KEY)))
        .isInstanceOfSatisfying(Conflict.class, e -> assertThat(e.currentRevision()).isEqualTo(7L));
  }

  @Test
  void siLaRevisionCambiaEnElStoreLaEdicionDaConflicto() {
    stubSession(session(CopilotStage.FOCUS, 4, 0, bundle(true), meta(false)));
    when(store.applyTurnResult(any())).thenReturn(new CopilotSessionStore.ApplyOutcome.RevisionConflict(5L));

    assertThatThrownBy(() -> service.patchDraft(ref(), draft(4L, upsertClaridad(), KEY)))
        .isInstanceOfSatisfying(Conflict.class, e -> assertThat(e.currentRevision()).isEqualTo(5L));
  }

  @Test
  void avanzarDeScopeAFocoCuandoElCursoEstaDefinido() {
    stubSession(session(CopilotStage.SCOPE, 0, 0, bundle(true), meta(false)));
    stubApplied();

    service.changeStage(ref(), "FOCUS", 0L);

    var command = applied();
    assertThat(command.stage()).isEqualTo(CopilotStage.FOCUS);
    assertThat(command.appended().kind()).isEqualTo(CopilotTurnKind.STAGE_CHANGE);
  }

  @Test
  void avanzarSinCompletarLaEtapaEsConflicto() {
    stubSession(session(CopilotStage.FOCUS, 0, 0, bundle(false), meta(false)));

    assertThatThrownBy(() -> service.changeStage(ref(), "CRITERIA", 0L))
        .isInstanceOfSatisfying(Conflict.class, e -> assertThat(e.code()).isEqualTo("COPILOT_STAGE_INCOMPLETE"));
    verify(store, never()).applyTurnResult(any());
  }

  @Test
  void saltarDosEtapasEsValidacionDeEtapa() {
    stubSession(session(CopilotStage.SCOPE, 0, 0, bundle(true), meta(false)));

    assertThatThrownBy(() -> service.changeStage(ref(), "CRITERIA", 0L))
        .isInstanceOfSatisfying(Validation.class,
            e -> assertThat(e.errors()).containsExactly(new Violation("stage", "STAGE_INVALID")));
  }

  @Test
  void unaEtapaInexistenteEsValidacion() {
    stubSession(session(CopilotStage.SCOPE, 0, 0, bundle(true), meta(false)));

    assertThatThrownBy(() -> service.changeStage(ref(), "NADA", 0L))
        .isInstanceOfSatisfying(Validation.class,
            e -> assertThat(e.errors()).containsExactly(new Violation("stage", "INVALID_VALUE")));
  }

  @Test
  void volverAUnaEtapaAnteriorSiempreEsPermitido() {
    stubSession(session(CopilotStage.FOCUS, 0, 0, bundle(false), meta(false)));
    stubApplied();

    service.changeStage(ref(), "SCOPE", 0L);

    assertThat(applied().stage()).isEqualTo(CopilotStage.SCOPE);
  }

  @Test
  void unaSesionEntregadaNoAdmiteMasEscrituras() {
    stubSession(session(CopilotStage.DONE, 9, 0, bundle(true), meta(true)));

    assertThatThrownBy(() -> service.submitTurn(ref(), turn(9L, "Hola", null, KEY)))
        .isInstanceOfSatisfying(Conflict.class, e -> {
          assertThat(e.code()).isEqualTo("COPILOT_REVISION_CONFLICT");
          assertThat(e.currentRevision()).isEqualTo(9L);
        });
    assertThatThrownBy(() -> service.patchDraft(ref(), draft(9L, upsertClaridad(), KEY)))
        .isInstanceOfSatisfying(Conflict.class, e -> assertThat(e.code()).isEqualTo("COPILOT_REVISION_CONFLICT"));
    assertThatThrownBy(() -> service.changeStage(ref(), "SUMMARY", 9L))
        .isInstanceOfSatisfying(Conflict.class, e -> assertThat(e.code()).isEqualTo("COPILOT_REVISION_CONFLICT"));
    verify(store, never()).applyTurnResult(any());
  }

  @Test
  void abandonarBorraLaSesion() {
    stubSession(session(CopilotStage.FOCUS, 0, 0, bundle(true), meta(false)));
    when(store.delete(ORG, COURSE, SESSION)).thenReturn(true);

    service.abandon(COURSE, SESSION, ACTOR);

    verify(store).delete(ORG, COURSE, SESSION);
  }

  @Test
  void abandonarUnaSesionAjenaNoBorraNada() {
    stubSession(withOwner(session(CopilotStage.FOCUS, 0, 0, bundle(true), meta(false)), OTHER));

    assertThatThrownBy(() -> service.abandon(COURSE, SESSION, ACTOR)).isInstanceOf(NotFound.class);
    verify(store, never()).delete(any(), any(), any());
  }

  // Guard real: curso con IA pedida (ai_enabled apagado, calibración PENDING) y permiso de calibración de Cursos.
  private CopilotSessionService withCalibrationPermission(CalibrationPermission permission) {
    CourseAiGuard real = new CourseAiGuard(courseCohortId -> CourseAiMode.NO_AI, courseCohortId -> permission);
    return new CopilotSessionService(store, queue, real, clock, skillCatalog, courseRubric);
  }

  @Test
  void conIaPedidaYCalibracionPendienteCreaLaSesion() {
    when(store.createOrGetActive(any(CopilotSession.class))).thenAnswer(call ->
        new CopilotSessionStore.Creation(call.getArgument(0), true));

    var resumed = withCalibrationPermission(CalibrationPermission.ALLOWED).createOrResume(COURSE, null, ACTOR);

    assertThat(resumed.created()).isTrue();
  }

  @Test
  void conIaPedidaYCalibracionPendienteEncolaElTurno() {
    stubSession(session(CopilotStage.FOCUS, 0, 0, bundle(true), meta(false)));
    when(store.findTurn(eq(ORG), eq(COURSE), eq(SESSION), any(UUID.class))).thenReturn(Optional.empty());
    when(store.addTeacherTurn(eq(ORG), eq(COURSE), eq(SESSION), any(CopilotTurn.class)))
        .thenAnswer(call -> Optional.of(new CopilotSessionStore.TurnInsert(call.getArgument(3), true)));

    var queued = withCalibrationPermission(CalibrationPermission.ALLOWED)
        .submitTurn(ref(), turn(0L, "Hola", null, KEY));

    assertThat(queued).isNotNull();
    verify(queue).submit(any(Submission.class), any(CallerIdentity.class));
  }

  @Test
  void sinPermisoDeCalibracionLaSesionYElTurnoDan403() {
    var denied = withCalibrationPermission(CalibrationPermission.DENIED);
    stubSession(session(CopilotStage.FOCUS, 0, 0, bundle(true), meta(false)));

    assertThatThrownBy(() -> denied.createOrResume(COURSE, null, ACTOR))
        .isInstanceOf(CourseAiDisabledException.class);
    assertThatThrownBy(() -> denied.submitTurn(ref(), turn(0L, "Hola", null, KEY)))
        .isInstanceOf(CourseAiDisabledException.class);
    verify(store, never()).createOrGetActive(any());
    verify(queue, never()).submit(any(), any());
  }

  @Test
  void conLaCohorteInexistenteLaSesionYElTurnoDan404() {
    var missing = withCalibrationPermission(CalibrationPermission.NOT_FOUND);
    stubSession(session(CopilotStage.FOCUS, 0, 0, bundle(true), meta(false)));

    assertThatThrownBy(() -> missing.createOrResume(COURSE, null, ACTOR))
        .isInstanceOf(CourseCohortNotFoundException.class);
    assertThatThrownBy(() -> missing.submitTurn(ref(), turn(0L, "Hola", null, KEY)))
        .isInstanceOf(CourseCohortNotFoundException.class);
    verify(queue, never()).submit(any(), any());
  }

  @Test
  void conCursosCaidoLaSesionYElTurnoDan503() {
    var down = withCalibrationPermission(CalibrationPermission.UNAVAILABLE);
    stubSession(session(CopilotStage.FOCUS, 0, 0, bundle(true), meta(false)));

    assertThatThrownBy(() -> down.createOrResume(COURSE, null, ACTOR))
        .isInstanceOf(CalibrationDependencyUnavailableException.class);
    assertThatThrownBy(() -> down.submitTurn(ref(), turn(0L, "Hola", null, KEY)))
        .isInstanceOf(CalibrationDependencyUnavailableException.class);
    verify(queue, never()).submit(any(), any());
  }

  private static Ref ref() {
    return new Ref(COURSE, SESSION, ACTOR);
  }

  private static TurnCommand turn(Long revision, String text, String focus, UUID key) {
    return new TurnCommand(revision, text, focus, key);
  }

  private static DraftCommand draft(Long revision, JsonNode patch, UUID key) {
    return new DraftCommand(revision, patch, key);
  }

  @Test
  void unaPropuestaPendienteBloqueaAvanzarDeEtapa() {
    ObjectNode metadata = (ObjectNode) meta(false);
    metadata.withArray("pending_proposals").addObject().put("id", KEY.toString())
        .put("stage", "FOCUS").put("status", "PENDING").set("ops", upsertClaridad());
    stubSession(session(CopilotStage.FOCUS, 0, 0, bundle(true), metadata));

    assertThatThrownBy(() -> service.changeStage(ref(), "CRITERIA", 0L))
        .isInstanceOfSatisfying(Conflict.class, e -> {
          assertThat(e.code()).isEqualTo("COPILOT_STAGE_INCOMPLETE");
          assertThat(e.errors()).contains(new Violation("checklist", "PROPOSAL_PENDING"));
        });
    verify(store, never()).applyTurnResult(any());
  }

  @Test
  void pedirCambioDeUnaPropuestaYaResueltaDaConflicto() {
    ObjectNode metadata = (ObjectNode) meta(false);
    metadata.withArray("pending_proposals").addObject().put("id", KEY.toString())
        .put("stage", "FOCUS").put("status", "ACCEPTED").set("ops", upsertClaridad());
    stubSession(session(CopilotStage.FOCUS, 0, 0, bundle(true), metadata));

    assertThatThrownBy(() -> service.submitTurn(ref(), turn(0L, "Cambiala", "proposal:" + KEY, KEY)))
        .isInstanceOfSatisfying(Conflict.class,
            e -> assertThat(e.code()).isEqualTo("COPILOT_PROPOSAL_NOT_PENDING"));
    verify(store, never()).applyTurnResult(any());
  }

  @Test
  void unaSesionNuevaEncolaLaAperturaDeScopeJuntoConLaSesion() {
    when(store.createOrGetActive(any(CopilotSession.class))).thenAnswer(call ->
        new CopilotSessionStore.Creation(call.getArgument(0), true));
    stubApplied();

    service.createOrResume(COURSE, null, ACTOR);

    verify(queue).submit(any(Submission.class), eq(ACTOR));
    var command = applied();
    assertThat(command.stage()).isNull();
    assertThat(command.requestTurnId()).isNull();
    assertThat(command.appended().kind()).isEqualTo(CopilotTurnKind.STAGE_CHANGE);
    assertThat(command.appended().status()).isEqualTo(CopilotTurnStatus.PENDING);
    assertThat(command.appended().text()).isNull();
    assertThat(command.appended().jobId()).isNull();
    verify(store).attachJob(command.appended().id(), job.id());
  }

  @Test
  void laAperturaGuardaElTurnoAntesDeEncolarElTrabajo() {
    when(store.createOrGetActive(any(CopilotSession.class))).thenAnswer(call ->
        new CopilotSessionStore.Creation(call.getArgument(0), true));
    stubApplied();

    service.createOrResume(COURSE, null, ACTOR);

    // Si el trabajo se encolara primero, el worker podría tomarlo sin turno y cerrarlo como omitido.
    UUID jobId = job.id();
    var order = org.mockito.Mockito.inOrder(store, queue);
    order.verify(store).applyTurnResult(any());
    order.verify(queue).submit(any(Submission.class), eq(ACTOR));
    order.verify(store).attachJob(any(UUID.class), eq(jobId));
  }

  @Test
  void elMensajeGuardaElTurnoAntesDeEncolarElTrabajoYLoCierraSiNoSePuedeEncolar() {
    stubSession(session(CopilotStage.FOCUS, 0, 0, bundle(true), meta(false)));
    when(store.findTurn(eq(ORG), eq(COURSE), eq(SESSION), any(UUID.class))).thenReturn(Optional.empty());
    when(store.addTeacherTurn(eq(ORG), eq(COURSE), eq(SESSION), any(CopilotTurn.class)))
        .thenAnswer(call -> Optional.of(new CopilotSessionStore.TurnInsert(call.getArgument(3), true)));

    service.submitTurn(ref(), turn(0L, "Hola", "dimensions[claridad].description", KEY));
    var order = org.mockito.Mockito.inOrder(store, queue);
    order.verify(store).addTeacherTurn(eq(ORG), eq(COURSE), eq(SESSION), any(CopilotTurn.class));
    order.verify(queue).submit(any(Submission.class), eq(ACTOR));

    // Si la cola falla, el turno no queda PENDING sin trabajo: se cierra FAILED y el docente reintenta.
    when(queue.submit(any(Submission.class), any(CallerIdentity.class)))
        .thenThrow(new IllegalStateException("cola caída"));
    org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.submitTurn(ref(),
        turn(0L, "Hola", "dimensions[claridad].description", UUID.randomUUID())))
        .isInstanceOf(IllegalStateException.class);
    verify(store).markFailed(any(UUID.class), eq("COPILOT_PROVIDER_UNAVAILABLE"));
  }

  @Test
  void retomarLaSesionActivaNoEncolaNiGuardaNada() {
    when(store.createOrGetActive(any(CopilotSession.class))).thenAnswer(call ->
        new CopilotSessionStore.Creation(call.getArgument(0), false));

    var resumed = service.createOrResume(COURSE, null, ACTOR);

    assertThat(resumed.created()).isFalse();
    verify(queue, never()).submit(any(Submission.class), any(CallerIdentity.class));
    verify(store, never()).applyTurnResult(any());
  }

  @Test
  void avanzarDeEtapaEncolaLaAperturaComoTurnoPendiente() {
    stubSession(session(CopilotStage.SCOPE, 0, 0, bundle(true), meta(false)));
    stubApplied();

    var snapshot = service.changeStage(ref(), "FOCUS", 0L);

    verify(queue).submit(any(Submission.class), eq(ACTOR));
    var appended = applied().appended();
    assertThat(appended.status()).isEqualTo(CopilotTurnStatus.PENDING);
    assertThat(appended.kind()).isEqualTo(CopilotTurnKind.STAGE_CHANGE);
    assertThat(appended.text()).isNull();
    assertThat(appended.jobId()).isNull();
    verify(store).attachJob(appended.id(), job.id());
    assertThat(snapshot.session().stage()).isEqualTo(CopilotStage.FOCUS);
  }

  @Test
  void volverAtrasNoEncolaApertura() {
    stubSession(session(CopilotStage.FOCUS, 0, 0, bundle(false), meta(false)));
    stubApplied();

    service.changeStage(ref(), "SCOPE", 0L);

    verify(queue, never()).submit(any(Submission.class), any(CallerIdentity.class));
    assertThat(applied().appended().status()).isEqualTo(CopilotTurnStatus.SUCCEEDED);
  }

  @Test
  void conElLimiteDeMensajesLaEtapaCambiaSinApertura() {
    stubSession(session(CopilotStage.SCOPE, 0, CopilotPolicy.MAX_MESSAGE_TURNS_PER_SESSION, bundle(true), meta(false)));
    stubApplied();

    service.changeStage(ref(), "FOCUS", 0L);

    verify(queue, never()).submit(any(Submission.class), any(CallerIdentity.class));
    assertThat(applied().stage()).isEqualTo(CopilotStage.FOCUS);
    assertThat(applied().appended().status()).isEqualTo(CopilotTurnStatus.SUCCEEDED);
  }

  @Test
  void avanzarConUnTurnoEnCursoNoDejaDosAperturasEnVuelo() {
    stubSession(session(CopilotStage.SCOPE, 0, 0, bundle(true), meta(false)));
    when(store.hasInFlightTurn(SESSION)).thenReturn(true);

    assertThatThrownBy(() -> service.changeStage(ref(), "FOCUS", 0L))
        .isInstanceOf(Conflict.class);
    verify(store, never()).applyTurnResult(any());
    verify(queue, never()).submit(any(Submission.class), any(CallerIdentity.class));
  }

  private void stubSession(CopilotSession session) {
    when(store.find(ORG, COURSE, SESSION)).thenReturn(Optional.of(session));
  }

  private void stubApplied() {
    when(store.applyTurnResult(any(CopilotSessionStore.ApplyTurnResult.class))).thenAnswer(call -> {
      CopilotSessionStore.ApplyTurnResult command = call.getArgument(0);
      CopilotSession next = session(command.stage() == null ? CopilotStage.FOCUS : command.stage(),
          command.expectedRevision() + 1, 0, command.bundleDraft(), command.draftMeta());
      return new CopilotSessionStore.ApplyOutcome.Applied(next, command.appended());
    });
  }

  private CopilotSessionStore.ApplyTurnResult applied() {
    var captor = ArgumentCaptor.forClass(CopilotSessionStore.ApplyTurnResult.class);
    verify(store).applyTurnResult(captor.capture());
    return captor.getValue();
  }

  private CopilotTurn turn(CopilotTurnStatus status, UUID jobId) {
    return new CopilotTurn(UUID.nameUUIDFromBytes((SESSION + ":" + KEY).getBytes()), SESSION, ORG, COURSE, 1,
        CopilotAuthor.TEACHER, CopilotTurnKind.MESSAGE, "Hola", null, null, null, status, null, null, null, null,
        jobId, KEY.toString(), NOW, NOW);
  }

  private JsonNode upsertClaridad() {
    ArrayNode patch = mapper.createArrayNode();
    patch.addObject().put("op", "upsert_dimension").put("key", "claridad").put("name", "Claridad nueva")
        .put("weight", 60).put("description", "Explica con claridad lo que hace.");
    return patch;
  }

  private ObjectNode bundle(boolean withDimensions) {
    ObjectNode bundle = mapper.createObjectNode().put("schema_version", 2).put("kind", "COURSE");
    var dimensions = bundle.putArray("dimensions");
    if (withDimensions) {
      dimensions.addObject().put("key", "claridad").put("name", "Claridad").put("weight", 60)
          .put("description", "Explica con claridad lo que hace.");
      dimensions.addObject().put("key", "autonomia").put("name", "Autonomía").put("weight", 40)
          .put("description", "Trabaja por su cuenta.");
    }
    bundle.putArray("golden_cases");
    bundle.putArray("skills");
    return bundle;
  }

  private JsonNode meta(boolean summaryApproved) {
    return CopilotDraftJson.toJson(new CopilotDraftMeta(List.of(), CopilotDraftMeta.SkillsDecision.SKIP,
        summaryApproved, false, List.of()), null, List.of());
  }

  private CopilotSession session(CopilotStage stage, long revision, int turns, JsonNode bundle, JsonNode meta) {
    return new CopilotSession(SESSION, ORG, COURSE, null, TEACHER, stage, bundle, meta, revision, turns, NOW, NOW,
        NOW.plusSeconds(30L * 24 * 3600));
  }

  private CopilotSession withExpiry(CopilotSession session, Instant expiresAt) {
    return new CopilotSession(session.id(), session.organizationId(), session.courseCohortId(),
        session.challengeId(), session.ownerUserId(), session.stage(), session.bundleDraft(), session.draftMeta(),
        session.revision(), session.turnCount(), session.createdAt(), session.updatedAt(), expiresAt);
  }

  private CopilotSession withOwner(CopilotSession session, UUID owner) {
    return new CopilotSession(session.id(), session.organizationId(), session.courseCohortId(),
        session.challengeId(), owner, session.stage(), session.bundleDraft(), session.draftMeta(),
        session.revision(), session.turnCount(), session.createdAt(), session.updatedAt(), session.expiresAt());
  }

  // ----- desafío: herencia de la rúbrica del curso -----

  private CopilotInheritedRubric courseRubric() {
    var dims = mapper.createArrayNode();
    dims.addObject().put("key", "claridad").put("name", "Claridad").put("weight", 100)
        .put("description", "Explica");
    return new CopilotInheritedRubric(dims);
  }

  @Test
  void unDesafioDeUnCursoCalibradoNaceHeredandoLaRubricaConSusDimensionesDeSoloLectura() {
    UUID challenge = UUID.randomUUID();
    when(courseRubric.inheritable(COURSE)).thenReturn(courseRubric());
    when(courseRubric.statusOf(any())).thenReturn(new CopilotCourseRubric.ChallengeStatus(true, false));
    when(store.createOrGetActive(any(CopilotSession.class))).thenAnswer(call ->
        new CopilotSessionStore.Creation(call.getArgument(0), true));

    var resumed = service.createOrResume(COURSE, challenge, ACTOR);

    var captor = ArgumentCaptor.forClass(CopilotSession.class);
    verify(store).createOrGetActive(captor.capture());
    CopilotSession created = captor.getValue();
    assertThat(created.bundleDraft().path("dimensions")).hasSize(1);
    assertThat(created.bundleDraft().at("/dimensions/0/key").asText()).isEqualTo("claridad");
    var meta = CopilotDraftJson.metaOf(created.draftMeta());
    assertThat(meta.ownRubric()).isFalse();
    assertThat(meta.skillsDecision()).isEqualTo(CopilotDraftMeta.SkillsDecision.INHERIT);
    assertThat(resumed.snapshot().challenge()).isEqualTo(new CopilotCourseRubric.ChallengeStatus(true, false));
  }

  @Test
  void unDesafioDeUnCursoSinCalibracionActivaNaceConRubricaPropiaYSinDimensiones() {
    when(courseRubric.statusOf(any())).thenReturn(new CopilotCourseRubric.ChallengeStatus(false, false));
    when(store.createOrGetActive(any(CopilotSession.class))).thenAnswer(call ->
        new CopilotSessionStore.Creation(call.getArgument(0), true));

    var resumed = service.createOrResume(COURSE, UUID.randomUUID(), ACTOR);

    var captor = ArgumentCaptor.forClass(CopilotSession.class);
    verify(store).createOrGetActive(captor.capture());
    assertThat(captor.getValue().bundleDraft().path("dimensions")).isEmpty();
    assertThat(CopilotDraftJson.metaOf(captor.getValue().draftMeta()).ownRubric()).isTrue();
    assertThat(resumed.snapshot().challenge()).isEqualTo(new CopilotCourseRubric.ChallengeStatus(false, false));
  }

  @Test
  void laSesionDeCursoNoLeeLaHerenciaNiTieneEstadoDeDesafio() {
    when(store.createOrGetActive(any(CopilotSession.class))).thenAnswer(call ->
        new CopilotSessionStore.Creation(call.getArgument(0), true));

    var resumed = service.createOrResume(COURSE, null, ACTOR);

    assertThat(resumed.snapshot().challenge()).isNull();
    org.mockito.Mockito.verify(courseRubric, org.mockito.Mockito.never()).inheritable(any());
  }

  @Test
  void laVistaDeUnaSesionLeeElEstadoDelDesafioDelColaborador() {
    ObjectNode bundle = mapper.createObjectNode().put("kind", "CHALLENGE");
    bundle.put("challenge_id", UUID.randomUUID().toString());
    CopilotSession session = new CopilotSession(SESSION, ORG, COURSE, null, TEACHER, CopilotStage.SCOPE, bundle,
        CopilotDraftJson.toJson(CopilotDraftMeta.empty(), null, List.of()), 0, 0, NOW, NOW, NOW.plusSeconds(3600));
    when(store.find(ORG, COURSE, SESSION)).thenReturn(Optional.of(session));
    when(courseRubric.statusOf(session)).thenReturn(new CopilotCourseRubric.ChallengeStatus(true, true));

    var snapshot = service.get(COURSE, SESSION, ACTOR);

    assertThat(snapshot.challenge()).isEqualTo(new CopilotCourseRubric.ChallengeStatus(true, true));
  }

  @Test
  void unParcheDeDesafioQueEditaLaRubricaHeredadaSeRechaza() {
    UUID challenge = UUID.randomUUID();
    ObjectNode bundle = mapper.createObjectNode().put("schema_version", 2).put("kind", "CHALLENGE");
    bundle.put("challenge_id", challenge.toString());
    bundle.putArray("dimensions").addObject().put("key", "claridad").put("name", "Claridad").put("weight", 100)
        .put("description", "Explica");
    bundle.putArray("golden_cases");
    CopilotSession session = new CopilotSession(SESSION, ORG, COURSE, challenge, TEACHER, CopilotStage.CRITERIA,
        bundle, CopilotDraftJson.toJson(new CopilotDraftMeta(List.of(), CopilotDraftMeta.SkillsDecision.INHERIT,
        false, false, List.of()), null, List.of()), 4, 0, NOW, NOW, NOW.plusSeconds(3600));
    when(store.find(ORG, COURSE, SESSION)).thenReturn(Optional.of(session));
    when(courseRubric.inheritable(COURSE)).thenReturn(courseRubric());
    var edit = mapper.createArrayNode();
    edit.addObject().put("op", "upsert_dimension").put("key", "claridad").put("name", "Otra").put("weight", 100)
        .put("description", "Otra");

    assertThatThrownBy(() -> service.patchDraft(new CopilotSessionService.Ref(COURSE, SESSION, ACTOR),
        new CopilotSessionService.DraftCommand(4L, edit, KEY)))
        .isInstanceOfSatisfying(CopilotException.Validation.class, e -> assertThat(e.errors())
            .extracting(CopilotException.Violation::code).containsExactly("RUBRIC_INHERITED"));

  }
}
