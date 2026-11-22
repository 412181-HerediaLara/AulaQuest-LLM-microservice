package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotInheritedRubric;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotCourseRubric;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore.ApplyOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore.ApplyTurnResult;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorAuthoringModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.context.CopilotContext;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.context.CopilotContextAssembler;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.prompt.CopilotPromptLimits;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotAuthor;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotSession;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotStage;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurn;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurnKind;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurnStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotSkillRules;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** El turno del copiloto con fakes de la sesión, el contexto y el modelo: éxito, reintento, fallas y conflictos. */
class CopilotTurnTaskTest {

  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID TEACHER = UUID.randomUUID();
  private static final UUID SESSION = UUID.randomUUID();
  private static final UUID TURN = UUID.randomUUID();
  private static final Instant NOW = Instant.parse("2026-11-16T12:00:00Z");
  private static final String VALID_REPLY = "{\"message\":\"Listo, ajusté la autonomía.\","
      + "\"quick_options\":[\"Sí\",\"Cambiar el peso\"],"
      + "\"patch\":[{\"op\":\"set_teacher_prompt\",\"text\":\"Evaluá con rigor la claridad.\"}]}";
  private static final String ANNOUNCES_WITHOUT_PATCH = "{\"message\":\"Te dejé una propuesta: aceptala o editala.\","
      + "\"patch\":[]}";
  private static final String UPSERT_AUTONOMY = "{\"message\":\"Ajusté la dimensión.\",\"patch\":["
      + "{\"op\":\"upsert_dimension\",\"key\":\"autonomia\",\"name\":\"Autonomía\",\"weight\":40,"
      + "\"description\":\"Trabaja solo, sin ayuda.\"}]}";

  private final ObjectMapper mapper = new ObjectMapper();
  private final CopilotSessionStore store = mock(CopilotSessionStore.class);
  private final EvaluatorAuthoringModelPort model = mock(EvaluatorAuthoringModelPort.class);
  private final CopilotContextAssembler assembler = mock(CopilotContextAssembler.class);
  private final CopilotTurnTask task = new CopilotTurnTask(model, store, assembler,
      new CopilotTurnSettings(CopilotPromptLimits.DEFAULT, 2000), new CopilotTurnRuntime(mapper, Clock.fixed(NOW, java.time.ZoneOffset.UTC)),
      null);

  private ObjectNode bundle;
  private CopilotSession session;
  private CopilotTurn turn;

  @BeforeEach
  void defaults() {
    bundle = twoDimensionBundle();
    session = session(bundle, CopilotDraftMeta.empty(), 3, CopilotStage.FOCUS);
    turn = teacherTurn(CopilotTurnStatus.PENDING, null, "Quiero que la claridad pese más");
    when(store.find(TestOrganization.ID, COURSE, SESSION)).thenReturn(Optional.of(session));
    when(store.findTurn(TestOrganization.ID, COURSE, SESSION, TURN)).thenReturn(Optional.of(turn));
    when(store.markRunning(any(), any(), any())).thenReturn(true);
    when(store.markFailed(any(), any())).thenReturn(true);
    when(store.recentTurns(any(), any(), any(), anyInt())).thenReturn(List.of(turn));
    when(store.applyTurnResult(any())).thenAnswer(inv -> applied(inv.getArgument(0)));
    when(assembler.skillRules(any())).thenReturn(CopilotSkillRules.NONE);
    when(assembler.assemble(any(), any(), any(), any(), any())).thenReturn(
        new CopilotContext(COURSE, List.of(), false, false, List.of(), List.of(), null, List.of(),
            false));
    when(model.ask(anyString(), anyString(), anyInt())).thenReturn(reply(VALID_REPLY));
  }

  @Test
  void aValidReplyUpdatesTheDraftAndSavesTheCopilotTurn() {
    String result = run();

    assertThat(result).contains("\"SUCCEEDED\"");
    ArgumentCaptor<ApplyTurnResult> command = ArgumentCaptor.forClass(ApplyTurnResult.class);
    verify(store).applyTurnResult(command.capture());
    ApplyTurnResult saved = command.getValue();
    assertThat(saved.expectedRevision()).isEqualTo(3);
    assertThat(saved.requestTurnId()).isEqualTo(TURN);
    assertThat(saved.appended().author()).isEqualTo(CopilotAuthor.COPILOT);
    assertThat(saved.appended().kind()).isEqualTo(CopilotTurnKind.MESSAGE);
    assertThat(saved.appended().text()).isEqualTo("Listo, ajusté la autonomía.");
    assertThat(saved.appended().quickOptions().get(0).asText()).isEqualTo("Sí");
    assertThat(saved.bundleDraft().path("teacher_prompt").asText()).isEqualTo("Evaluá con rigor la claridad.");
    assertThat(saved.draftMeta().path("edits").get(0).path("by").asText()).isEqualTo("COPILOT");
    verify(store).markRunning(TURN, "READING_CONTEXT", null);
    verify(store).markRunning(TURN, "DRAFTING", null);
    verify(store).markRunning(TURN, "VALIDATING", null);
    verify(store, never()).markFailed(any(), any());
  }

  @Test
  void dimensionDelModeloQuedaPendiente() {
    when(model.ask(anyString(), anyString(), anyInt())).thenReturn(reply(UPSERT_AUTONOMY));
    assertThat(run()).contains("\"SUCCEEDED\"");
    ArgumentCaptor<ApplyTurnResult> command = ArgumentCaptor.forClass(ApplyTurnResult.class);
    verify(store).applyTurnResult(command.capture());
    var saved = command.getValue();
    assertThat(saved.bundleDraft().at("/dimensions/1/description").asText()).isEqualTo("Trabaja solo.");
    assertThat(saved.draftMeta().at("/pending_proposals/0/stage").asText()).isEqualTo("FOCUS");
    assertThat(saved.draftMeta().at("/pending_proposals/0/status").asText()).isEqualTo("PENDING");
  }

  @Test
  void reemplazaLaPropuestaPendienteDeLaMismaEtapa() {
    ObjectNode metadata = (ObjectNode) session.draftMeta();
    metadata.withArray("pending_proposals").addObject().put("id", UUID.randomUUID().toString())
        .put("stage", "FOCUS").put("status", "PENDING");
    when(model.ask(anyString(), anyString(), anyInt())).thenReturn(reply(UPSERT_AUTONOMY));
    assertThat(run()).contains("\"SUCCEEDED\"");
    ArgumentCaptor<ApplyTurnResult> command = ArgumentCaptor.forClass(ApplyTurnResult.class);
    verify(store).applyTurnResult(command.capture());
    JsonNode proposals = command.getValue().draftMeta().path("pending_proposals");
    assertThat(proposals.get(0).path("status").asText()).isEqualTo("SUPERSEDED");
    assertThat(proposals.get(1).path("status").asText()).isEqualTo("PENDING");
  }

  @Test
  void criteriosDelModeloQuedanPendientes() {
    session = session(twoDimensionBundle(), CopilotDraftMeta.empty(), 3, CopilotStage.CRITERIA);
    when(store.find(TestOrganization.ID, COURSE, SESSION)).thenReturn(Optional.of(session));
    when(model.ask(anyString(), anyString(), anyInt())).thenReturn(reply(UPSERT_AUTONOMY));
    assertThat(run()).contains("\"SUCCEEDED\"");
    ArgumentCaptor<ApplyTurnResult> command = ArgumentCaptor.forClass(ApplyTurnResult.class);
    verify(store).applyTurnResult(command.capture());
    assertThat(command.getValue().draftMeta().at("/pending_proposals/0/stage").asText())
        .isEqualTo("CRITERIA");
  }

  @Test
  void theModelIsToldWhenTheChecklistOfTheStageIsCompleteSoItSuggestsInsteadOfAsking() {
    bundle.put("kind", "COURSE");
    session = session(bundle, CopilotDraftMeta.empty(), 3, CopilotStage.SCOPE);
    when(store.find(TestOrganization.ID, COURSE, SESSION)).thenReturn(Optional.of(session));

    assertThat(run()).contains("\"SUCCEEDED\"");

    ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
    verify(model).ask(anyString(), prompt.capture(), anyInt());
    assertThat(prompt.getValue()).contains("Checklist de la etapa: completo. Etapa siguiente: FOCUS");
  }

  @Test
  void aPendingProposalKeepsTheStageIncompleteInThePrompt() {
    ObjectNode metadata = (ObjectNode) session.draftMeta();
    metadata.withArray("pending_proposals").addObject().put("id", UUID.randomUUID().toString())
        .put("stage", "FOCUS").put("status", "PENDING").putArray("ops");

    assertThat(run()).contains("\"SUCCEEDED\"");

    ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
    verify(model).ask(anyString(), prompt.capture(), anyInt());
    assertThat(prompt.getValue()).contains("Checklist de la etapa: incompleto.");
  }

  @Test
  void pedirCambioIncluyeLaPropuestaEnElPrompt() {
    String id = UUID.randomUUID().toString();
    ObjectNode metadata = (ObjectNode) session.draftMeta();
    metadata.withArray("pending_proposals").addObject().put("id", id)
        .put("stage", "FOCUS").put("status", "PENDING")
        .putArray("ops").addObject().put("op", "upsert_dimension").put("key", "autonomia");
    turn = teacherTurn(CopilotTurnStatus.PENDING, "proposal:" + id, "Rehacela");
    when(store.findTurn(TestOrganization.ID, COURSE, SESSION, TURN)).thenReturn(Optional.of(turn));
    when(model.ask(anyString(), anyString(), anyInt())).thenReturn(reply(UPSERT_AUTONOMY));
    assertThat(run()).contains("\"SUCCEEDED\"");
    ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
    verify(model).ask(anyString(), prompt.capture(), anyInt());
    assertThat(prompt.getValue()).contains("propuesta_a_rehacer").contains("autonomia");
  }

  @Test
  void theCallIsAttributedToTheCalibrationCopilotAndItsOutputCap() {
    run();

    verify(model).ask(anyString(), anyString(), eq(2000));
    assertThat(task.kind()).isEqualTo(AuthoringJobKind.COPILOT_TURN);
    assertThat(task.domain()).isEqualTo(AiCallDomain.CALIBRATION_COPILOT);
  }

  @Test
  void anEmptyReplyFailsWithProviderUnavailableAndKeepsTheDraft() {
    when(model.ask(anyString(), anyString(), anyInt())).thenReturn(reply("   "));

    assertThat(run()).contains("COPILOT_PROVIDER_UNAVAILABLE");

    verify(store).markFailed(TURN, "COPILOT_PROVIDER_UNAVAILABLE");
    verify(store, never()).applyTurnResult(any());
  }

  @Test
  void anInvalidReplyIsRetriedOnceWithTheErrorsInThePrompt() {
    when(model.ask(anyString(), anyString(), anyInt())).thenReturn(reply("no es json"), reply(VALID_REPLY));

    assertThat(run()).contains("\"SUCCEEDED\"");

    ArgumentCaptor<String> prompts = ArgumentCaptor.forClass(String.class);
    verify(model, times(2)).ask(anyString(), prompts.capture(), anyInt());
    assertThat(prompts.getAllValues().get(0)).doesNotContain("error_validacion");
    assertThat(prompts.getAllValues().get(1)).contains("error_validacion");
    verify(store).applyTurnResult(any());
    verify(store, never()).markFailed(any(), any());
  }

  @Test
  void threeInvalidRepliesFailWithInvalidResponseAndTheDraftIsUntouched() {
    when(model.ask(anyString(), anyString(), anyInt())).thenReturn(reply("no es json"), reply("tampoco"));

    assertThat(run()).contains("COPILOT_INVALID_RESPONSE");

    verify(model, times(3)).ask(anyString(), anyString(), anyInt());
    verify(store).markFailed(TURN, "COPILOT_INVALID_RESPONSE");
    verify(store, never()).applyTurnResult(any());
  }

  @Test
  void aThirdAttemptWithTheErrorsCanStillSucceed() {
    when(model.ask(anyString(), anyString(), anyInt())).thenReturn(reply("no es json"), reply("tampoco"),
        reply(VALID_REPLY));

    assertThat(run()).contains("\"SUCCEEDED\"");

    ArgumentCaptor<String> prompts = ArgumentCaptor.forClass(String.class);
    verify(model, times(3)).ask(anyString(), prompts.capture(), anyInt());
    assertThat(prompts.getAllValues().get(2)).contains("error_validacion").contains("NOT_JSON");
    verify(store).applyTurnResult(any());
    verify(store, never()).markFailed(any(), any());
  }

  @Test
  void aSkillKeyOutsideTheCatalogIsRejectedAndTheRetryCarriesTheSkillError() {
    when(assembler.skillRules(any())).thenReturn(new CopilotSkillRules(Set.of("tdd"), null));
    String unknown = "{\"message\":\"Sumé una skill.\",\"patch\":[{\"op\":\"select_skill\",\"key\":\"inventada\"}]}";
    String known = "{\"message\":\"Sumé tdd.\",\"patch\":[{\"op\":\"select_skill\",\"key\":\"tdd\"}]}";
    when(model.ask(anyString(), anyString(), anyInt())).thenReturn(reply(unknown), reply(known));

    assertThat(run()).contains("\"SUCCEEDED\"");

    ArgumentCaptor<String> prompts = ArgumentCaptor.forClass(String.class);
    verify(model, times(2)).ask(anyString(), prompts.capture(), anyInt());
    assertThat(prompts.getAllValues().get(1)).contains("error_validacion").contains("SKILL_UNKNOWN");
    ArgumentCaptor<ApplyTurnResult> command = ArgumentCaptor.forClass(ApplyTurnResult.class);
    verify(store).applyTurnResult(command.capture());
    assertThat(command.getValue().bundleDraft().path("skills")).isEmpty();
    assertThat(command.getValue().draftMeta().path("pending_proposals").get(0).path("stage").asText())
        .isEqualTo("SKILLS");
  }

  @Test
  void anInlineSkillRejectedByTheSanitizerNeverReachesTheDraft() {
    when(assembler.skillRules(any())).thenReturn(new CopilotSkillRules(Set.of(),
        (name, markdown) -> Optional.of("regla")));
    String inline = "{\"message\":\"Escribí una skill.\",\"patch\":[{\"op\":\"attach_skill_markdown\","
        + "\"name\":\"Pauta\",\"markdown\":\"Usá curl\"}]}";
    when(model.ask(anyString(), anyString(), anyInt())).thenReturn(reply(inline));

    assertThat(run()).contains("COPILOT_INVALID_RESPONSE");

    verify(store, never()).applyTurnResult(any());
  }

  @Test
  void theTurnReadsTheCatalogForTheSessionOwner() {
    run();

    verify(assembler).assemble(eq(COURSE), any(), eq(session.ownerUserId()), any(), any());
    verify(assembler).skillRules(session.ownerUserId());
  }

  @Test
  void aNoteFromTheModelIsRejectedAndRetried() {
    String withNote = "{\"message\":\"Puse la nota.\",\"patch\":[{\"op\":\"set_case_note\",\"case\":0,"
        + "\"key\":\"claridad\",\"score\":70}]}";
    when(model.ask(anyString(), anyString(), anyInt())).thenReturn(reply(withNote), reply(VALID_REPLY));

    assertThat(run()).contains("\"SUCCEEDED\"");

    verify(model, times(2)).ask(anyString(), anyString(), anyInt());
    verify(store).applyTurnResult(any());
  }

  @Test
  void aNoteFromTheModelNeverGoesThroughWhenItKeepsRepeating() {
    String withNote = "{\"message\":\"Puse la nota.\",\"patch\":[{\"op\":\"set_case_note\",\"case\":0,"
        + "\"key\":\"claridad\",\"score\":70}]}";
    when(model.ask(anyString(), anyString(), anyInt())).thenReturn(reply(withNote));

    assertThat(run()).contains("COPILOT_INVALID_RESPONSE");

    verify(store, never()).applyTurnResult(any());
  }

  @Test
  void aChangeOutsideTheFocusIsRejected() {
    turn = teacherTurn(CopilotTurnStatus.PENDING, "dimensions[claridad].description", "Ajustá la autonomía");
    when(store.findTurn(TestOrganization.ID, COURSE, SESSION, TURN)).thenReturn(Optional.of(turn));
    when(store.recentTurns(any(), any(), any(), anyInt())).thenReturn(List.of(turn));
    when(model.ask(anyString(), anyString(), anyInt())).thenReturn(reply(UPSERT_AUTONOMY));

    assertThat(run()).contains("COPILOT_INVALID_RESPONSE");

    verify(store, never()).applyTurnResult(any());
  }

  @Test
  void aTimeoutOrAProviderFailureEndsAsProviderUnavailable() {
    doThrow(new ModelTimeoutException("tardó")).when(model).ask(anyString(), anyString(), anyInt());
    assertThat(run()).contains("COPILOT_PROVIDER_UNAVAILABLE");

    doThrow(new ModelUnavailableException("límite del proveedor agotado (429)"))
        .when(model).ask(anyString(), anyString(), anyInt());
    assertThat(run()).contains("COPILOT_PROVIDER_UNAVAILABLE");

    verify(store, times(2)).markFailed(TURN, "COPILOT_PROVIDER_UNAVAILABLE");
    verify(store, never()).applyTurnResult(any());
  }

  @Test
  void anUnexpectedFailureStillClosesTheTurn() {
    when(model.ask(anyString(), anyString(), anyInt())).thenThrow(new IllegalArgumentException("roto"));

    assertThat(run()).contains("COPILOT_PROVIDER_UNAVAILABLE");

    verify(store).markFailed(TURN, "COPILOT_PROVIDER_UNAVAILABLE");
  }

  @Test
  void anExhaustedBudgetEndsAsQuotaExceeded() {
    when(model.ask(anyString(), anyString(), anyInt())).thenThrow(
        new BudgetExceededException(ModelFunction.CALIBRATION_COPILOT, "sin cupo"));

    assertThat(run()).contains("COPILOT_QUOTA_EXCEEDED");

    verify(store).markFailed(TURN, "COPILOT_QUOTA_EXCEEDED");
    verify(store, never()).applyTurnResult(any());
  }

  @Test
  void aCourseWithoutAiEndsAsAiDisabled() {
    when(model.ask(anyString(), anyString(), anyInt())).thenThrow(
        new CourseAiDisabledException(COURSE, AiCallDomain.CALIBRATION_COPILOT));

    assertThat(run()).contains("COPILOT_AI_DISABLED");

    verify(store).markFailed(TURN, "COPILOT_AI_DISABLED");
  }

  @Test
  void aRevisionChangeReappliesTheSamePatchOnTheCurrentDraft() {
    ObjectNode edited = twoDimensionBundle();
    edited.put("teacher_prompt", "Escrito a mano por el docente.");
    CopilotSession changed = session(edited, CopilotDraftMeta.empty(), 5, CopilotStage.FOCUS);
    when(store.find(TestOrganization.ID, COURSE, SESSION)).thenReturn(Optional.of(session), Optional.of(changed));
    when(store.applyTurnResult(any())).thenReturn(new ApplyOutcome.RevisionConflict(5), applied(null));

    assertThat(run()).contains("\"SUCCEEDED\"");

    ArgumentCaptor<ApplyTurnResult> commands = ArgumentCaptor.forClass(ApplyTurnResult.class);
    verify(store, times(2)).applyTurnResult(commands.capture());
    assertThat(commands.getAllValues().get(1).expectedRevision()).isEqualTo(5);
    assertThat(commands.getAllValues().get(1).bundleDraft().path("teacher_prompt").asText())
        .isEqualTo("Evaluá con rigor la claridad.");
    verify(store, never()).markFailed(TURN, "COPILOT_REVISION_CONFLICT");
  }

  @Test
  void aRevisionChangeThatMakesThePatchInvalidFailsWithRevisionConflict() {
    // El docente agregó dimensiones a mano: el borrador vigente ya tiene 10 y la nueva autonomía no entra.
    ObjectNode tenDimensions = mapper.createObjectNode();
    tenDimensions.put("schema_version", 2);
    ArrayNode dimensions = tenDimensions.putArray("dimensions");
    for (int i = 1; i <= 10; i++) {
      dimensions.addObject().put("key", "k" + i).put("name", "K " + i).put("weight", 10).put("description", "d" + i);
    }
    CopilotSession changed = session(tenDimensions, CopilotDraftMeta.empty(), 5, CopilotStage.FOCUS);
    when(model.ask(anyString(), anyString(), anyInt())).thenReturn(reply(UPSERT_AUTONOMY));
    when(store.find(TestOrganization.ID, COURSE, SESSION)).thenReturn(Optional.of(session), Optional.of(changed));
    when(store.applyTurnResult(any())).thenReturn(new ApplyOutcome.RevisionConflict(5));

    assertThat(run()).contains("COPILOT_REVISION_CONFLICT");

    verify(store, times(1)).applyTurnResult(any());
    verify(store).markFailed(TURN, "COPILOT_REVISION_CONFLICT");
  }

  @Test
  void aFinishedTurnDoesNothing() {
    turn = teacherTurn(CopilotTurnStatus.SUCCEEDED, null, "Ya respondido");
    when(store.findTurn(TestOrganization.ID, COURSE, SESSION, TURN)).thenReturn(Optional.of(turn));

    assertThat(run()).contains("\"SKIPPED\"");

    verify(model, never()).ask(anyString(), anyString(), anyInt());
    verify(store, never()).markRunning(any(), any(), any());
    verify(store, never()).applyTurnResult(any());
  }

  @Test
  void aTurnThatStopsBeingInFlightWhileQueuedIsSkipped() {
    when(store.markRunning(TURN, "READING_CONTEXT", null)).thenReturn(false);

    assertThat(run()).contains("\"SKIPPED\"");

    verify(model, never()).ask(anyString(), anyString(), anyInt());
  }

  @Test
  void aMissingSessionOrTurnDoesNothing() {
    when(store.find(TestOrganization.ID, COURSE, SESSION)).thenReturn(Optional.empty());

    assertThat(run()).contains("\"SKIPPED\"");

    verify(model, never()).ask(anyString(), anyString(), anyInt());
  }

  @Test
  void aClosedSessionFailsTheTurnInsteadOfLeavingItPending() {
    session = session(bundle, CopilotDraftMeta.empty(), 3, CopilotStage.ABANDONED);
    when(store.find(TestOrganization.ID, COURSE, SESSION)).thenReturn(Optional.of(session));

    assertThat(run()).contains("COPILOT_SESSION_NOT_FOUND");

    verify(model, never()).ask(anyString(), anyString(), anyInt());
    verify(store).markFailed(TURN, "COPILOT_SESSION_NOT_FOUND");
  }

  @Test
  void requestCasesDoNotGenerateCasesAndAreKeptAsPendingRequests() {
    String withCases = "{\"message\":\"Pido casos.\",\"patch\":[{\"op\":\"request_cases\",\"cases\":["
        + "{\"targets\":{\"claridad\":80,\"autonomia\":30}}]}]}";
    when(model.ask(anyString(), anyString(), anyInt())).thenReturn(reply(withCases));

    assertThat(run()).contains("\"SUCCEEDED\"");

    ArgumentCaptor<ApplyTurnResult> command = ArgumentCaptor.forClass(ApplyTurnResult.class);
    verify(store).applyTurnResult(command.capture());
    JsonNode pending = command.getValue().draftMeta().path("pending_case_requests");
    assertThat(pending).hasSize(1);
    assertThat(pending.get(0).path("targets").path("claridad").asInt()).isEqualTo(80);
    assertThat(command.getValue().bundleDraft().path("golden_cases")).isEmpty();
  }

  @Test
  void theSessionsStageSuggestionIsSavedButTheStageDoesNotMove() {
    String suggesting = "{\"message\":\"¿Pasamos a criterios?\",\"stage_suggestion\":\"CRITERIA\"}";
    when(model.ask(anyString(), anyString(), anyInt())).thenReturn(reply(suggesting));

    run();

    ArgumentCaptor<ApplyTurnResult> command = ArgumentCaptor.forClass(ApplyTurnResult.class);
    verify(store).applyTurnResult(command.capture());
    assertThat(command.getValue().appended().stageSuggestion()).isEqualTo("CRITERIA");
    assertThat(command.getValue().stage()).isNull();
  }

  @Test
  void lasOperacionesDirectasSeAplicanAunqueLaDimensionQuedePendiente() {
    String mixed = "{\"message\":\"Ajusté el prompt y la dimensión.\",\"patch\":["
        + "{\"op\":\"set_teacher_prompt\",\"text\":\"Evaluá con rigor la claridad.\"},"
        + "{\"op\":\"upsert_dimension\",\"key\":\"autonomia\",\"name\":\"Autonomía\",\"weight\":40,"
        + "\"description\":\"Trabaja solo, sin ayuda.\"}]}";
    when(model.ask(anyString(), anyString(), anyInt())).thenReturn(reply(mixed));

    assertThat(run()).contains("\"SUCCEEDED\"");

    ArgumentCaptor<ApplyTurnResult> command = ArgumentCaptor.forClass(ApplyTurnResult.class);
    verify(store).applyTurnResult(command.capture());
    var saved = command.getValue();
    assertThat(saved.bundleDraft().path("teacher_prompt").asText()).isEqualTo("Evaluá con rigor la claridad.");
    assertThat(saved.bundleDraft().at("/dimensions/1/description").asText()).isEqualTo("Trabaja solo.");
    assertThat(saved.draftMeta().at("/pending_proposals/0/ops/0/op").asText()).isEqualTo("upsert_dimension");
  }

  @Test
  void laPropuestaSobreviveAUnaRevisionNuevaSinAplicarse() {
    ObjectNode edited = twoDimensionBundle();
    edited.put("teacher_prompt", "Escrito a mano por el docente.");
    CopilotSession changed = session(edited, CopilotDraftMeta.empty(), 5, CopilotStage.FOCUS);
    when(model.ask(anyString(), anyString(), anyInt())).thenReturn(reply(UPSERT_AUTONOMY));
    when(store.find(TestOrganization.ID, COURSE, SESSION)).thenReturn(Optional.of(session), Optional.of(changed));
    when(store.applyTurnResult(any())).thenReturn(new ApplyOutcome.RevisionConflict(5), applied(null));

    assertThat(run()).contains("\"SUCCEEDED\"");

    ArgumentCaptor<ApplyTurnResult> commands = ArgumentCaptor.forClass(ApplyTurnResult.class);
    verify(store, times(2)).applyTurnResult(commands.capture());
    var retry = commands.getAllValues().get(1);
    assertThat(retry.expectedRevision()).isEqualTo(5);
    assertThat(retry.draftMeta().at("/pending_proposals/0/status").asText()).isEqualTo("PENDING");
    assertThat(retry.bundleDraft().at("/dimensions/1/description").asText()).isEqualTo("Trabaja solo.");
  }

  @Test
  void pedirCambioSobreUnaPropuestaResueltaEnElMedioDaRevisionConflicto() {
    String id = UUID.randomUUID().toString();
    ObjectNode open = CopilotDraftJson.toJson(CopilotDraftMeta.empty(), null, List.of());
    open.withArray(CopilotDraftJson.PENDING_PROPOSALS).addObject().put("id", id).put("stage", "FOCUS")
        .put("status", "PENDING").putArray("ops").addObject().put("op", "upsert_dimension").put("key", "autonomia");
    ObjectNode rejected = open.deepCopy();
    ((ObjectNode) rejected.withArray(CopilotDraftJson.PENDING_PROPOSALS).get(0)).put("status", "REJECTED");
    session = rawSession(twoDimensionBundle(), open, 3);
    CopilotSession changed = rawSession(twoDimensionBundle(), rejected, 4);
    turn = teacherTurn(CopilotTurnStatus.PENDING, "proposal:" + id, "Rehacela");
    when(store.findTurn(TestOrganization.ID, COURSE, SESSION, TURN)).thenReturn(Optional.of(turn));
    when(store.find(TestOrganization.ID, COURSE, SESSION)).thenReturn(Optional.of(session), Optional.of(changed));
    when(store.applyTurnResult(any())).thenReturn(new ApplyOutcome.RevisionConflict(4));
    when(model.ask(anyString(), anyString(), anyInt())).thenReturn(reply(UPSERT_AUTONOMY));

    assertThat(run()).contains("COPILOT_REVISION_CONFLICT");

    verify(store, times(1)).applyTurnResult(any());
    verify(store).markFailed(TURN, "COPILOT_REVISION_CONFLICT");
  }

  @Test
  void aStageOpeningWithoutAProposalIsRetriedWithItsCodeAndFailsAfterThreeAttempts() {
    session = session(emptyBundle(), CopilotDraftMeta.empty(), 3, CopilotStage.FOCUS);
    openingFor(session);
    when(model.ask(anyString(), anyString(), anyInt())).thenReturn(reply(ANNOUNCES_WITHOUT_PATCH));

    assertThat(run()).contains("COPILOT_INVALID_RESPONSE");

    ArgumentCaptor<String> prompts = ArgumentCaptor.forClass(String.class);
    verify(model, times(3)).ask(anyString(), prompts.capture(), anyInt());
    assertThat(prompts.getAllValues().get(2)).contains("OPENING_WITHOUT_PROPOSAL");
    verify(store, never()).applyTurnResult(any());
    verify(store).markFailed(TURN, "COPILOT_INVALID_RESPONSE");
  }

  @Test
  void aStageOpeningWithItsProposalIsSavedAtTheFirstAttemptAndTheOpeningIsMarkedInThePrompt() {
    session = session(emptyBundle(), CopilotDraftMeta.empty(), 3, CopilotStage.FOCUS);
    openingFor(session);
    when(model.ask(anyString(), anyString(), anyInt())).thenReturn(reply(UPSERT_AUTONOMY));

    assertThat(run()).contains("\"SUCCEEDED\"");

    ArgumentCaptor<String> prompts = ArgumentCaptor.forClass(String.class);
    verify(model, times(1)).ask(anyString(), prompts.capture(), anyInt());
    assertThat(prompts.getValue()).contains("<apertura_etapa>").doesNotContain("<mensaje_docente>");
    verify(store).applyTurnResult(any());
  }

  @Test
  void aStageOpeningWithoutProposalIsAllowedWhenTheStageAlreadyHasAPendingOne() {
    ObjectNode meta = CopilotDraftJson.toJson(CopilotDraftMeta.empty(), null, List.of());
    meta.putArray(CopilotDraftJson.PENDING_PROPOSALS).addObject().put("id", "p1").put("stage", "FOCUS")
        .put("status", "PENDING").set("ops", mapper.createArrayNode());
    session = new CopilotSession(SESSION, TestOrganization.ID, COURSE, null, TEACHER, CopilotStage.FOCUS,
        emptyBundle(), meta, 3, 1, NOW, NOW, NOW.plusSeconds(86_400));
    openingFor(session);
    when(model.ask(anyString(), anyString(), anyInt())).thenReturn(reply(ANNOUNCES_WITHOUT_PATCH));

    assertThat(run()).contains("\"SUCCEEDED\"");
    verify(model, times(1)).ask(anyString(), anyString(), anyInt());
  }

  @Test
  void failedAttemptsLogViolationCodesAndPathsWithoutTeacherTextOrRawReply() {
    var logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(CopilotChatDrafter.class);
    var appender = new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
    appender.start();
    logger.addAppender(appender);
    try {
      String secretTeacherText = "MENSAJE_PRIVADO_DEL_DOCENTE";
      String secretRawReply = "{\"message\":\"RESPUESTA_CRUDA_SECRETA\",\"patch\":[]}";
      session = session(emptyBundle(), CopilotDraftMeta.empty(), 3, CopilotStage.FOCUS);
      turn = teacherTurn(CopilotTurnStatus.PENDING, null, secretTeacherText);
      when(store.find(TestOrganization.ID, COURSE, SESSION)).thenReturn(Optional.of(session));
      when(store.findTurn(TestOrganization.ID, COURSE, SESSION, TURN)).thenReturn(Optional.of(turn));
      when(model.ask(anyString(), anyString(), anyInt())).thenReturn(reply(
          "{\"message\":\"RESPUESTA_CRUDA_SECRETA\",\"patch\":[{\"op\":\"upsert_dimension\",\"key\":\"uno\",\"weight\":50}]}"));

      assertThat(run()).contains("COPILOT_INVALID_RESPONSE");

      List<String> messages = appender.list.stream()
          .map(ch.qos.logback.classic.spi.ILoggingEvent::getFormattedMessage).toList();
      assertThat(messages).anyMatch(msg -> msg.contains("/patch/0/op REQUIRED"));
      assertThat(messages).noneMatch(msg -> msg.contains(secretTeacherText) || msg.contains("RESPUESTA_CRUDA_SECRETA"));
    } finally {
      logger.detachAppender(appender);
    }
  }

  // Un turno de apertura: sin texto del docente, en PENDING, de tipo STAGE_CHANGE.
  private void openingFor(CopilotSession current) {
    turn = new CopilotTurn(TURN, SESSION, TestOrganization.ID, COURSE, 1, CopilotAuthor.COPILOT,
        CopilotTurnKind.STAGE_CHANGE, null, null, null, null, CopilotTurnStatus.PENDING, null, null, null, null,
        null, null, NOW, NOW);
    when(store.find(TestOrganization.ID, COURSE, SESSION)).thenReturn(Optional.of(current));
    when(store.findTurn(TestOrganization.ID, COURSE, SESSION, TURN)).thenReturn(Optional.of(turn));
  }

  private static ObjectNode emptyBundle() {
    var node = new ObjectMapper().createObjectNode();
    node.put("schema_version", 2).put("kind", "COURSE");
    node.putArray("dimensions");
    node.putArray("golden_cases");
    node.putArray("skills");
    return node;
  }

  private String run() {
    return run(task);
  }

  private String run(CopilotTurnTask target) {
    String payload = "{\"session_id\":\"" + SESSION + "\",\"turn_id\":\"" + TURN + "\"}";
    AtomicReference<String> out = new AtomicReference<>();
    AiCallScope.with(new AiCallAttribution(AiCallDomain.CALIBRATION_COPILOT, COURSE, TEACHER), () -> {
      out.set(TestOrganization.rows().call(TestOrganization.ID, COURSE, () -> target.run(payload)));
      return null;
    });
    return out.get();
  }

  /** Resultado de un cambio aplicado: la sesión devuelta no la lee la tarea, solo cuenta que se aplicó. */
  private static ApplyOutcome applied(ApplyTurnResult command) {
    var stub = new CopilotSession(SESSION, TestOrganization.ID, COURSE, null, TEACHER, CopilotStage.FOCUS,
        JsonNodeFactory.instance.objectNode(), JsonNodeFactory.instance.objectNode(), 4, 1, NOW, NOW, NOW);
    return new ApplyOutcome.Applied(stub, null);
  }

  private static ModelInvocationResult reply(String text) {
    return new ModelInvocationResult(text, "fake", "fake-calibration-copilot", 10, 5);
  }

  private CopilotSession session(ObjectNode draft, CopilotDraftMeta meta, long revision, CopilotStage stage) {
    return new CopilotSession(SESSION, TestOrganization.ID, COURSE, null, TEACHER, stage, draft,
        CopilotDraftJson.toJson(meta, null, List.of()), revision, 1, NOW, NOW, NOW.plusSeconds(86_400));
  }

  private static CopilotSession rawSession(ObjectNode draft, JsonNode meta, long revision) {
    return new CopilotSession(SESSION, TestOrganization.ID, COURSE, null, TEACHER, CopilotStage.FOCUS, draft, meta,
        revision, 1, NOW, NOW, NOW.plusSeconds(86_400));
  }

  private CopilotTurn teacherTurn(CopilotTurnStatus status, String focus, String text) {
    return new CopilotTurn(TURN, SESSION, TestOrganization.ID, COURSE, 1, CopilotAuthor.TEACHER,
        CopilotTurnKind.MESSAGE, text, null, null, focus, status, null, null, null, null, null, null, NOW, NOW);
  }

  private ObjectNode twoDimensionBundle() {
    ObjectNode node = mapper.createObjectNode();
    node.put("schema_version", 2);
    node.put("kind", "COURSE");
    ArrayNode dimensions = node.putArray("dimensions");
    dimensions.addObject().put("key", "claridad").put("name", "Claridad").put("weight", 60)
        .put("description", "Se entiende.");
    dimensions.addObject().put("key", "autonomia").put("name", "Autonomía").put("weight", 40)
        .put("description", "Trabaja solo.");
    return node;
  }

  // ----- desafío: herencia de la rúbrica del curso y desafío congelado -----

  private CopilotTurnTask taskWith(CopilotCourseRubric rubric) {
    return new CopilotTurnTask(model, store, assembler, new CopilotTurnSettings(CopilotPromptLimits.DEFAULT, 2000),
        new CopilotTurnRuntime(mapper, Clock.fixed(NOW, java.time.ZoneOffset.UTC), rubric), null);
  }

  private void challengeSession(boolean ownRubric) {
    UUID challenge = UUID.randomUUID();
    bundle.put("kind", "CHALLENGE");
    bundle.put("challenge_id", challenge.toString());
    var meta = new CopilotDraftMeta(List.of(), CopilotDraftMeta.SkillsDecision.INHERIT, false, ownRubric, List.of());
    session = new CopilotSession(SESSION, TestOrganization.ID, COURSE, challenge, TEACHER, CopilotStage.CRITERIA,
        bundle, CopilotDraftJson.toJson(meta, null, List.of()), 3, 1, NOW, NOW, NOW.plusSeconds(86_400));
    when(store.find(TestOrganization.ID, COURSE, SESSION)).thenReturn(Optional.of(session));
  }

  @Test
  void theCopilotCannotEditTheRubricAChallengeInheritsFromTheCourse() {
    var rubric = mock(CopilotCourseRubric.class);
    when(rubric.inheritable(COURSE)).thenReturn(new CopilotInheritedRubric(mapper.createArrayNode()));
    challengeSession(false);
    when(model.ask(anyString(), anyString(), anyInt())).thenReturn(reply(UPSERT_AUTONOMY));

    assertThat(run(taskWith(rubric))).contains("COPILOT_INVALID_RESPONSE");

    verify(store, never()).applyTurnResult(any());
    verify(model, times(3)).ask(anyString(), anyString(), anyInt());
    verify(model, atLeastOnce()).ask(anyString(), argThat(prompt -> prompt.contains("RUBRIC_INHERITED")), anyInt());
  }

  @Test
  void theCopilotCannotMakeAChallengeInheritWhenTheCourseHasNoActiveCalibration() {
    var rubric = mock(CopilotCourseRubric.class);
    when(rubric.inheritable(COURSE)).thenReturn(CopilotInheritedRubric.unavailable());
    challengeSession(true);
    when(model.ask(anyString(), anyString(), anyInt())).thenReturn(reply("{\"message\":\"Heredo.\",\"patch\":["
        + "{\"op\":\"set_scope\",\"kind\":\"CHALLENGE\",\"challenge_id\":\"" + session.challengeId()
        + "\",\"own_rubric\":false}]}"));

    assertThat(run(taskWith(rubric))).contains("COPILOT_INVALID_RESPONSE");

    verify(store, never()).applyTurnResult(any());
    verify(model, times(3)).ask(anyString(), anyString(), anyInt());
    verify(model, atLeastOnce()).ask(anyString(), argThat(prompt -> prompt.contains("CHALLENGE_RUBRIC_NOT_INHERITABLE")), anyInt());
  }

  @Test
  void aFrozenChallengeTellsTheModelThatTheNewCalibrationDoesNotReplaceIt() {
    var rubric = mock(CopilotCourseRubric.class);
    when(rubric.inheritable(COURSE)).thenReturn(CopilotInheritedRubric.unavailable());
    challengeSession(true);
    when(rubric.frozen(COURSE, session.challengeId())).thenReturn(true);

    assertThat(run(taskWith(rubric))).contains("\"SUCCEEDED\"");

    verify(model).ask(anyString(), argThat(prompt -> prompt.contains("ya está congelado")), anyInt());
  }

  @Test
  void aCourseSessionNeverAsksIfTheChallengeIsFrozen() {
    var rubric = mock(CopilotCourseRubric.class);
    when(rubric.inheritable(COURSE)).thenReturn(CopilotInheritedRubric.unavailable());

    assertThat(run(taskWith(rubric))).contains("\"SUCCEEDED\"");

    verify(rubric, never()).frozen(any(), any());
    verify(model).ask(anyString(), argThat(prompt -> !prompt.contains("congelado")), anyInt());
  }
}
