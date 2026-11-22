package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore.ApplyOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore.ApplyTurnResult;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorAuthoringModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases.CopilotCaseRunner;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases.CopilotCases;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases.CopilotCaseService;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.context.CopilotContext;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.context.CopilotContextAssembler;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.prompt.CopilotPromptLimits;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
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
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Un turno de chat que pide casos: si el borrador los acepta, se encolan y salen de pending_case_requests. */
class CopilotTurnTaskCasesTest {

  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID TEACHER = UUID.randomUUID();
  private static final UUID SESSION = UUID.randomUUID();
  private static final UUID TURN = UUID.randomUUID();
  private static final Instant NOW = Instant.parse("2026-11-16T12:00:00Z");
  private static final String REQUEST_CASES = "{\"message\":\"Armo los casos.\",\"patch\":["
      + "{\"op\":\"request_cases\",\"cases\":[{\"targets\":{\"claridad\":80,\"autonomia\":30}}]}]}";

  private final ObjectMapper mapper = new ObjectMapper();
  private final CopilotSessionStore store = mock(CopilotSessionStore.class);
  private final EvaluatorAuthoringModelPort model = mock(EvaluatorAuthoringModelPort.class);
  private final CopilotContextAssembler assembler = mock(CopilotContextAssembler.class);
  private final CopilotCaseRunner caseRunner = mock(CopilotCaseRunner.class);
  private final CopilotCaseService caseService = mock(CopilotCaseService.class);
  private final CopilotTurnTask task = new CopilotTurnTask(model, store, assembler,
      new CopilotTurnSettings(CopilotPromptLimits.DEFAULT, 2000), new CopilotTurnRuntime(mapper, Clock.fixed(NOW, ZoneOffset.UTC)),
      new CopilotCases(caseRunner, caseService));

  @BeforeEach
  void defaults() {
    CopilotTurn turn = new CopilotTurn(TURN, SESSION, TestOrganization.ID, COURSE, 1, CopilotAuthor.TEACHER,
        CopilotTurnKind.MESSAGE, "Armá casos", null, null, null, CopilotTurnStatus.PENDING, null, null, null, null,
        null, null, NOW, NOW);
    when(store.find(TestOrganization.ID, COURSE, SESSION)).thenReturn(Optional.of(session(CopilotStage.CASES,
        draftMeta(null))));
    when(store.findTurn(TestOrganization.ID, COURSE, SESSION, TURN)).thenReturn(Optional.of(turn));
    when(store.markRunning(any(), any(), any())).thenReturn(true);
    when(store.recentTurns(any(), any(), any(), anyInt())).thenReturn(List.of());
    when(store.applyTurnResult(any())).thenAnswer(inv -> new ApplyOutcome.Applied(null, null));
    when(assembler.skillRules(any())).thenReturn(CopilotSkillRules.NONE);
    when(assembler.assemble(any(), any(), any(), any(), any())).thenReturn(
        new CopilotContext(COURSE, List.of(), false, false, List.of(), List.of(), null, List.of(),
            false));
    when(model.ask(anyString(), anyString(), anyInt())).thenReturn(
        new ModelInvocationResult(REQUEST_CASES, "fake", "fake-calibration-copilot", 10, 5));
  }

  @Test
  void siElBorradorAceptaLosCasosSeEncolanYSaleDePending() {
    when(caseService.canQueueGeneration(any(), any(), any())).thenReturn(true);

    String result = run();

    assertThat(result).contains("\"SUCCEEDED\"");
    verify(caseService).queueGeneration(any(), any(), eq(List.of(Map.of("claridad", 80, "autonomia", 30))));
    assertThat(pendingIn(applied())).isEmpty();
  }

  @Test
  void siElBorradorNoAceptaLosCasosQuedanPendientesYNoSeEncolan() {
    when(caseService.canQueueGeneration(any(), any(), any())).thenReturn(false);

    run();

    verify(caseService, never()).queueGeneration(any(), any(), any());
    assertThat(pendingIn(applied())).hasSize(1);
  }

  @Test
  void unCasoQueYaEstabaPendienteSeEncolaJuntoConElNuevo() {
    when(store.find(TestOrganization.ID, COURSE, SESSION)).thenReturn(Optional.of(session(CopilotStage.CASES,
        draftMeta(Map.of("claridad", 10, "autonomia", 90)))));
    when(caseService.canQueueGeneration(any(), any(), any())).thenReturn(true);

    run();

    verify(caseService).queueGeneration(any(), any(), eq(List.of(Map.of("claridad", 10, "autonomia", 90),
        Map.of("claridad", 80, "autonomia", 30))));
  }

  @Test
  void unTurnoDeCasosSeDespachaAlEjecutorYNoAlModeloDeChat() {
    CopilotTurn generate = new CopilotTurn(TURN, SESSION, TestOrganization.ID, COURSE, 1, CopilotAuthor.TEACHER,
        CopilotTurnKind.GENERATE_CASES, null, null, null, null, CopilotTurnStatus.PENDING, null, null, null, null,
        null, null, NOW, NOW);
    when(store.findTurn(TestOrganization.ID, COURSE, SESSION, TURN)).thenReturn(Optional.of(generate));
    when(caseRunner.run(any(), any())).thenReturn(new CopilotCaseRunner.Outcome(true, null));

    String result = run();

    assertThat(result).contains("\"SUCCEEDED\"");
    verify(caseRunner).run(any(), eq(generate));
    verify(model, never()).ask(anyString(), anyString(), anyInt());
  }

  private String run() {
    String payload = "{\"session_id\":\"" + SESSION + "\",\"turn_id\":\"" + TURN + "\"}";
    AtomicReference<String> out = new AtomicReference<>();
    AiCallScope.with(new AiCallAttribution(AiCallDomain.CALIBRATION_COPILOT, COURSE, TEACHER), () -> {
      out.set(TestOrganization.rows().call(TestOrganization.ID, COURSE, () -> task.run(payload)));
      return null;
    });
    return out.get();
  }

  private ApplyTurnResult applied() {
    ArgumentCaptor<ApplyTurnResult> captor = ArgumentCaptor.forClass(ApplyTurnResult.class);
    verify(store, org.mockito.Mockito.atLeastOnce()).applyTurnResult(captor.capture());
    return captor.getValue();
  }

  private static JsonNode pendingIn(ApplyTurnResult saved) {
    return saved.draftMeta().get(CopilotDraftJson.PENDING_CASE_REQUESTS);
  }

  private JsonNode draftMeta(Map<String, Integer> pendingTargets) {
    JsonNode base = CopilotDraftJson.toJson(CopilotDraftMeta.empty(), null,
        pendingTargets == null ? List.of() : List.of(pendingTargets));
    return base;
  }

  private CopilotSession session(CopilotStage stage, JsonNode draftMeta) {
    return new CopilotSession(SESSION, TestOrganization.ID, COURSE, null, TEACHER, stage, bundle(), draftMeta, 4, 1,
        NOW, NOW, NOW.plusSeconds(86_400L * 30));
  }

  private ObjectNode bundle() {
    ObjectNode node = mapper.createObjectNode();
    node.put("schema_version", 2);
    node.put("kind", "COURSE");
    var dimensions = node.putArray("dimensions");
    dimensions.addObject().put("key", "claridad").put("name", "Claridad").put("weight", 60)
        .put("description", "Explica con claridad.");
    dimensions.addObject().put("key", "autonomia").put("name", "Autonomía").put("weight", 40)
        .put("description", "Trabaja solo.");
    node.putArray("golden_cases");
    return node;
  }
}
