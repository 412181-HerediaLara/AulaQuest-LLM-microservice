package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore.ApplyOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore.ApplyTurnResult;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorAuthoringModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.ProposedCaseScorer;
import ar.edu.utn.frc.tup.piv.llm.application.service.ProposedCaseTeamScorer;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.GoldenCaseDrafter;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn.CopilotDraftJson;
import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn.CopilotTurnTask;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotAuthor;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.ArbiterReading;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.ArbiterSide;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.EvaluationLevel;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.MemberReading;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.TeamDimensionOutcome;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.TeamResolution;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotSession;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotStage;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurn;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurnKind;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotTurnStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.CaseStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.RehearsalState;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricDimensionSpec;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.TargetMode;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.ReviewStatus;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** La generación y el ensayo de casos corridos sobre fakes: progreso, fallas parciales, procedencia y conflictos. */
class CopilotCaseRunnerTest {

  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID TEACHER = UUID.randomUUID();
  private static final UUID SESSION = UUID.randomUUID();
  private static final UUID TURN = UUID.randomUUID();
  private static final Instant NOW = Instant.parse("2026-11-16T12:00:00Z");
  private static final String CASE_JSON = "{\"transcript\":[{\"role\":\"STUDENT\",\"content\":\"¿Cómo empiezo?\"},"
      + "{\"role\":\"TUTOR\",\"content\":\"Leé el enunciado.\"}],"
      + "\"score_justifications\":{\"claridad\":\"Pregunta lo justo.\",\"autonomia\":\"Pide ayuda.\"}}";

  private final ObjectMapper mapper = new ObjectMapper();
  private final EvaluatorAuthoringModelPort model = mock(EvaluatorAuthoringModelPort.class);
  private final ProposedCaseScorer scorer = mock(ProposedCaseScorer.class);
  private final ProposedCaseTeamScorer teamScorer = mock(ProposedCaseTeamScorer.class);
  private final CopilotRehearsalSetup setup = mock(CopilotRehearsalSetup.class);
  private final CopilotSessionStore store = mock(CopilotSessionStore.class);
  private final CopilotCaseRunner runner = new CopilotCaseRunner(
      new GoldenCaseDrafter(model, scorer, mapper, 2, 10, 20), teamScorer, setup, store, mapper,
      Clock.fixed(NOW, ZoneOffset.UTC));

  @BeforeEach
  void defaults() {
    when(store.markRunning(any(), any(), any())).thenReturn(true);
    when(model.ask(anyString(), anyString())).thenReturn(reply(CASE_JSON));
    when(store.applyTurnResult(any())).thenAnswer(inv -> new ApplyOutcome.Applied(null, null));
    when(scorer.score(any(), any(), any(), any())).thenReturn(Map.of("claridad", 70, "autonomia", 40));
    when(teamScorer.score(any(), any(), any(), any(), any())).thenReturn(
        new ProposedCaseTeamScorer.Result(Map.of("claridad", 70, "autonomia", 40), List.of()));
    when(setup.of(any())).thenReturn(ProposedCaseTeamScorer.Package.NONE);
  }

  @Test
  void generaTresCasosConProgresoYReferenciaElObjetivoConProcedenciaTarget() {
    CopilotSession session = session(CopilotStage.CASES, bundle(0), null, null);
    CopilotTurn turn = turn(CopilotTurnKind.GENERATE_CASES, requestPatch(
        Map.of("claridad", 80, "autonomia", 30), Map.of("claridad", 20, "autonomia", 90),
        Map.of("claridad", 50, "autonomia", 50)));

    var outcome = runner.run(session, turn);

    assertThat(outcome.succeeded()).isTrue();
    verify(store, times(3)).markRunning(eq(TURN), eq("GENERATING_CASE"), any());
    ApplyTurnResult saved = applied();
    assertThat(saved.requestTurnId()).isEqualTo(TURN);
    assertThat(saved.appended()).isNull();
    JsonNode golden = saved.bundleDraft().get("golden_cases");
    assertThat(golden).hasSize(3);
    assertThat(golden.get(0).path("reference_scores").path("claridad").asInt()).isEqualTo(80);
    assertThat(golden.get(0).path("reference_scores").path("autonomia").asInt()).isEqualTo(30);
    assertThat(golden.get(0).path("score_source").path("claridad").asText()).isEqualTo("TARGET");
    assertThat(golden.get(0).path("score_source").path("autonomia").asText()).isEqualTo("TARGET");
    assertThat(golden.get(0).path("transcript")).hasSize(2);
    assertThat(golden.get(0).has("challenge_context")).isFalse();
    List<CaseStatus> statuses = meta(saved).caseStatus();
    assertThat(statuses).hasSize(3);
    assertThat(statuses.get(2).status()).isEqualTo(ReviewStatus.TO_REVIEW);
    assertThat(statuses.get(2).rehearsal()).isEqualTo(RehearsalState.NONE);
  }

  @Test
  void unCasoQueFallaAMitadConservaLosAnterioresYTerminaFallido() {
    when(model.ask(anyString(), anyString())).thenReturn(reply(CASE_JSON))
        .thenThrow(new ModelUnavailableException("proveedor caído"));
    CopilotSession session = session(CopilotStage.CASES, bundle(0), null, null);
    CopilotTurn turn = turn(CopilotTurnKind.GENERATE_CASES, requestPatch(
        Map.of("claridad", 80, "autonomia", 30), Map.of("claridad", 20, "autonomia", 90),
        Map.of("claridad", 50, "autonomia", 50)));

    var outcome = runner.run(session, turn);

    assertThat(outcome.succeeded()).isFalse();
    assertThat(outcome.errorCode()).isEqualTo(CopilotTurnTask.PROVIDER_UNAVAILABLE);
    verify(model, times(2)).ask(anyString(), anyString());
    ApplyTurnResult saved = applied();
    assertThat(saved.requestTurnId()).isNull();
    assertThat(saved.bundleDraft().get("golden_cases")).hasSize(1);
    assertThat(meta(saved).caseStatus()).hasSize(1);
    // Un progreso al empezar cada caso (1 de 3 y 2 de 3) y otro al fallar, con los que quedaron (1 de 3).
    verify(store, times(3)).markRunning(eq(TURN), eq("GENERATING_CASE"), any());
  }

  @Test
  void elReintentoDeUnTurnoQueFalloAMitadGeneraSoloLosCasosQueFaltan() {
    Map<String, Integer> target = Map.of("claridad", 70, "autonomia", 40);
    CopilotTurn turn = turn(CopilotTurnKind.GENERATE_CASES,
        requestPatch(target, target, target, target, target, target));
    // Se piden 6 casos y el proveedor falla en el cuarto: quedan 3 guardados.
    when(model.ask(anyString(), anyString())).thenReturn(reply(CASE_JSON), reply(CASE_JSON), reply(CASE_JSON))
        .thenThrow(new ModelUnavailableException("proveedor caído"));
    var first = runner.run(session(CopilotStage.CASES, bundle(0), null, null), turn);
    assertThat(first.succeeded()).isFalse();
    ApplyTurnResult partial = applied();
    assertThat(partial.bundleDraft().get("golden_cases")).hasSize(3);
    assertThat(partial.draftMeta().path(CopilotDraftJson.GENERATED_BY_TURN).path(TURN.toString()).asInt())
        .isEqualTo(3);

    // El docente reintenta con la misma clave: el turno corre sobre el borrador que dejó el primer intento.
    org.mockito.Mockito.reset(model);
    when(model.ask(anyString(), anyString())).thenReturn(reply(CASE_JSON));
    CopilotSession afterFailure = new CopilotSession(SESSION, TestOrganization.ID, COURSE, null, TEACHER,
        CopilotStage.CASES, partial.bundleDraft(), partial.draftMeta(), 5, 2, NOW, NOW,
        NOW.plusSeconds(86_400L * 30));
    var retry = runner.run(afterFailure, turn);

    assertThat(retry.succeeded()).isTrue();
    verify(model, times(3)).ask(anyString(), anyString());
    ApplyTurnResult saved = applied();
    assertThat(saved.requestTurnId()).isEqualTo(TURN);
    assertThat(saved.bundleDraft().get("golden_cases")).hasSize(6);
    assertThat(meta(saved).caseStatus()).hasSize(6);
    assertThat(saved.draftMeta().has(CopilotDraftJson.GENERATED_BY_TURN)).isFalse();
    // El progreso del reintento sigue la cuenta del pedido completo: arranca en el 4 de 6.
    ArgumentCaptor<JsonNode> progress = ArgumentCaptor.forClass(JsonNode.class);
    verify(store, org.mockito.Mockito.atLeastOnce()).markRunning(eq(TURN), eq("GENERATING_CASE"),
        progress.capture());
    assertThat(progress.getAllValues().get(progress.getAllValues().size() - 3))
        .isEqualTo(mapper.createObjectNode().put("current", 4).put("total", 6));
  }

  @Test
  void dosFallasSeguidasAcumulanLosCasosGuardadosDelTurno() {
    Map<String, Integer> target = Map.of("claridad", 70, "autonomia", 40);
    CopilotTurn turn = turn(CopilotTurnKind.GENERATE_CASES, requestPatch(target, target, target));
    when(model.ask(anyString(), anyString())).thenReturn(reply(CASE_JSON))
        .thenThrow(new ModelUnavailableException("proveedor caído"));
    runner.run(session(CopilotStage.CASES, bundle(0), null, null), turn);
    ApplyTurnResult partial = applied();

    org.mockito.Mockito.reset(model);
    when(model.ask(anyString(), anyString())).thenReturn(reply(CASE_JSON))
        .thenThrow(new ModelUnavailableException("proveedor caído"));
    runner.run(new CopilotSession(SESSION, TestOrganization.ID, COURSE, null, TEACHER, CopilotStage.CASES,
        partial.bundleDraft(), partial.draftMeta(), 5, 2, NOW, NOW, NOW.plusSeconds(86_400L * 30)), turn);

    ApplyTurnResult saved = applied();
    assertThat(saved.requestTurnId()).isNull();
    assertThat(saved.bundleDraft().get("golden_cases")).hasSize(2);
    assertThat(saved.draftMeta().path(CopilotDraftJson.GENERATED_BY_TURN).path(TURN.toString()).asInt())
        .isEqualTo(2);
  }

  @Test
  void unCasoConFormaInvalidaFallaComoRespuestaInvalidaSinGuardarlo() {
    when(model.ask(anyString(), anyString())).thenReturn(reply("{\"transcript\":\"no es una lista\"}"));
    CopilotSession session = session(CopilotStage.CASES, bundle(0), null, null);
    CopilotTurn turn = turn(CopilotTurnKind.GENERATE_CASES, requestPatch(Map.of("claridad", 80, "autonomia", 30)));

    var outcome = runner.run(session, turn);

    assertThat(outcome.errorCode()).isEqualTo(CopilotTurnTask.INVALID_RESPONSE);
    verify(store, never()).applyTurnResult(any());
  }

  @Test
  void unDesafioGuardaSuEnunciadoComoChallengeContextSinSolucion() {
    UUID challenge = UUID.randomUUID();
    CopilotSession session = session(CopilotStage.CASES, bundleWithStatement("Sumá dos números."), challenge, null);
    CopilotTurn turn = turn(CopilotTurnKind.GENERATE_CASES, requestPatch(Map.of("claridad", 80, "autonomia", 30)));

    runner.run(session, turn);

    JsonNode golden = applied().bundleDraft().get("golden_cases").get(0);
    assertThat(golden.path("challenge_context").asText()).isEqualTo("Sumá dos números.");
    assertThat(golden.has("solution")).isFalse();
    assertThat(golden.has("solucion")).isFalse();
  }

  @Test
  void cadaCasoGuardaCuantosIntentosLlevoYSiQuedoFueraDeTolerancia() {
    CopilotSession session = session(CopilotStage.CASES, bundle(0), null, null);
    CopilotTurn turn = turn(CopilotTurnKind.GENERATE_CASES, requestPatch(Map.of("claridad", 80, "autonomia", 30)));

    var outcome = runner.run(session, turn);

    assertThat(outcome.succeeded()).isTrue();
    var generation = meta(applied()).caseStatus().get(0).generation();
    assertThat(generation.attempts()).isEqualTo(1);
    assertThat(generation.outsideTolerance()).isFalse();
    verify(scorer, times(1)).score(any(), any(), any(), any());
  }

  @Test
  void siElEnsayoCaeFueraDeToleranciaRegeneraElCasoConElMismoObjetivoYLaReferenciaSigueSiendoElObjetivo() {
    when(scorer.score(any(), any(), any(), any()))
        .thenReturn(Map.of("claridad", 0, "autonomia", 100))
        .thenReturn(Map.of("claridad", 80, "autonomia", 30));
    CopilotSession session = session(CopilotStage.CASES, bundle(0), null, null);
    CopilotTurn turn = turn(CopilotTurnKind.GENERATE_CASES, requestPatch(Map.of("claridad", 80, "autonomia", 30)));

    var outcome = runner.run(session, turn);

    assertThat(outcome.succeeded()).isTrue();
    verify(model, times(2)).ask(anyString(), anyString());
    ApplyTurnResult saved = applied();
    var generation = meta(saved).caseStatus().get(0).generation();
    assertThat(generation.attempts()).isEqualTo(2);
    assertThat(generation.outsideTolerance()).isFalse();
    JsonNode golden = saved.bundleDraft().get("golden_cases").get(0);
    assertThat(golden.path("reference_scores").path("claridad").asInt()).isEqualTo(80);
    assertThat(golden.path("score_source").path("claridad").asText()).isEqualTo("TARGET");
    assertThat(meta(saved).caseStatus().get(0).rehearsal()).isEqualTo(RehearsalState.NONE);
  }

  @Test
  void enModoLevelsElCasoSeEscribeConLaPlantillaV6YLaReferenciaEsLaNotaDelAncla() {
    CopilotCaseRunner levels = new CopilotCaseRunner(
        new GoldenCaseDrafter(model, scorer, mapper,
            new GoldenCaseDrafter.Options(2, 10, 20, 1, TargetMode.LEVELS)), teamScorer, setup, store, mapper,
        Clock.fixed(NOW, ZoneOffset.UTC));
    when(scorer.score(any(), any(), any(), any())).thenReturn(Map.of("claridad", 90, "autonomia", 25));
    CopilotSession session = session(CopilotStage.CASES, bundle(0), null, null);
    CopilotTurn turn = turn(CopilotTurnKind.GENERATE_CASES, requestPatch(Map.of("claridad", 80, "autonomia", 30)));

    var outcome = levels.run(session, turn);

    assertThat(outcome.succeeded()).isTrue();
    var system = ArgumentCaptor.forClass(String.class);
    var user = ArgumentCaptor.forClass(String.class);
    verify(model).ask(system.capture(), user.capture());
    assertThat(system.getValue()).startsWith("TAREA: CASO_GOLDEN_SET_V6");
    assertThat(user.getValue()).contains("NIVELES: {\"claridad\":\"HIGH\",\"autonomia\":\"LOW\"}");
    // La rúbrica va entera entre sus etiquetas; el bloque del nivel pedido trae solo la conducta de ese nivel.
    String requested = user.getValue().substring(user.getValue().indexOf("<nivel_pedido>"));
    assertThat(requested).contains("claridad conducta alta").contains("autonomia conducta baja")
        .doesNotContain("claridad conducta baja").doesNotContain("autonomia conducta alta")
        .doesNotContain("conducta media");
    JsonNode golden = applied().bundleDraft().get("golden_cases").get(0);
    assertThat(golden.path("reference_scores").path("claridad").asInt()).isEqualTo(90);
    assertThat(golden.path("reference_scores").path("autonomia").asInt()).isEqualTo(25);
    assertThat(golden.path("score_source").path("claridad").asText()).isEqualTo("TARGET");
  }

  @Test
  void conVariosEnsayosElFiltroUsaLaMedianaYUnEnsayoCaidoNoInvalidaElCaso() {
    CopilotCaseRunner repeated = new CopilotCaseRunner(
        new GoldenCaseDrafter(model, scorer, mapper,
            new GoldenCaseDrafter.Options(2, 10, 20, 3, TargetMode.EXACT)), teamScorer, setup, store, mapper,
        Clock.fixed(NOW, ZoneOffset.UTC));
    var turnCount = new java.util.concurrent.atomic.AtomicInteger();
    when(scorer.score(any(), any(), any(), any())).thenAnswer(call -> {
      switch (turnCount.getAndIncrement()) {
        case 0:
          throw new ModelUnavailableException("timeout");
        case 1:
          return Map.of("claridad", 0, "autonomia", 100);
        default:
          return Map.of("claridad", 80, "autonomia", 30);
      }
    });
    CopilotSession session = session(CopilotStage.CASES, bundle(0), null, null);
    CopilotTurn turn = turn(CopilotTurnKind.GENERATE_CASES, requestPatch(Map.of("claridad", 80, "autonomia", 30)));

    var outcome = repeated.run(session, turn);

    // Dos ensayos válidos de tres: la mediana de un par promedia 0 y 80 (40) y 100 y 30 (65): fuera de
    // tolerancia, se regenera una vez; en la segunda vuelta los tres ensayos dan lo pedido.
    assertThat(outcome.succeeded()).isTrue();
    verify(scorer, times(6)).score(any(), any(), any(), any());
    verify(model, times(2)).ask(anyString(), anyString());
    var generation = meta(applied()).caseStatus().get(0).generation();
    assertThat(generation.attempts()).isEqualTo(2);
  }

  @Test
  void sinLosTresNivelesNiSeGeneraNiSeLlamaAlModelo() {
    ObjectNode bundle = bundle(0);
    ((ObjectNode) bundle.get("dimensions").get(0)).remove("levels");
    CopilotSession session = session(CopilotStage.CASES, bundle, null, null);
    CopilotTurn turn = turn(CopilotTurnKind.GENERATE_CASES, requestPatch(Map.of("claridad", 80, "autonomia", 30)));

    var outcome = runner.run(session, turn);

    assertThat(outcome.succeeded()).isFalse();
    assertThat(outcome.errorCode()).isEqualTo("COPILOT_VALIDATION");
    verify(model, never()).ask(anyString(), anyString());
    verify(store, never()).applyTurnResult(any());
  }

  @Test
  void ensayoDeUnCasoGuardaSoloLasNotasDelEnsayoYRespetaElStaleAlPasarADone() {
    CopilotSession session = session(CopilotStage.CASES, bundleWithCases(2), null,
        meta(CaseStatus.initial(0), new CaseStatus(1, ReviewStatus.TO_REVIEW, RehearsalState.STALE, null)));
    CopilotTurn turn = turnWithFocus(CopilotTurnKind.REHEARSE, "golden_cases[0]");

    var outcome = runner.run(session, turn);

    assertThat(outcome.succeeded()).isTrue();
    ApplyTurnResult saved = applied();
    assertThat(saved.bundleDraft()).isNull();
    assertThat(saved.requestTurnId()).isEqualTo(TURN);
    CaseStatus first = meta(saved).caseStatus().get(0);
    assertThat(first.rehearsal()).isEqualTo(RehearsalState.DONE);
    assertThat(first.rehearsalScores()).containsEntry("claridad", 70).containsEntry("autonomia", 40);
    assertThat(meta(saved).caseStatus().get(1).rehearsal()).isEqualTo(RehearsalState.STALE);
    verify(teamScorer, times(1)).score(any(), any(), any(), any(), any());
  }

  @Test
  void ensayoPuntuaConLasAnclasDelBorradorYLasNotasFijas() {
    CopilotSession session = session(CopilotStage.REHEARSAL, bundleWithCases(1), null, null);

    runner.run(session, turnWithFocus(CopilotTurnKind.REHEARSE, null));

    var captor = ArgumentCaptor.forClass(List.class);
    verify(teamScorer).score(captor.capture(), any(), any(), any(), any());
    @SuppressWarnings("unchecked")
    List<RubricDimensionSpec> dimensions = captor.getValue();
    assertThat(dimensions).extracting(RubricDimensionSpec::key).containsExactly("claridad", "autonomia");
    RubricDimensionSpec claridad = dimensions.get(0);
    assertThat(claridad.anchors().low().referenceScore()).isEqualTo(25);
    assertThat(claridad.anchors().medium().referenceScore()).isEqualTo(60);
    assertThat(claridad.anchors().high().referenceScore()).isEqualTo(90);
    assertThat(claridad.anchors().medium().behavior()).isEqualTo("claridad conducta media");
    assertThat(claridad.anchors().high().example()).isEqualTo("Ejemplo alto");
  }

  @Test
  void ensayoSinLosTresNivelesFallaConCopilotValidationAntesDePuntuar() {
    ObjectNode bundle = bundleWithCases(1);
    ((ObjectNode) bundle.get("dimensions").get(1).get("levels")).remove("high");
    CopilotSession session = session(CopilotStage.REHEARSAL, bundle, null, null);

    var outcome = runner.run(session, turnWithFocus(CopilotTurnKind.REHEARSE, null));

    assertThat(outcome.succeeded()).isFalse();
    assertThat(outcome.errorCode()).isEqualTo("COPILOT_VALIDATION");
    verify(teamScorer, never()).score(any(), any(), any(), any(), any());
    verify(store, never()).applyTurnResult(any());
  }

  @Test
  void ensayoDeTodosSaltaLosCasosQueElDocenteSalteo() {
    CopilotSession session = session(CopilotStage.REHEARSAL, bundleWithCases(2), null,
        meta(new CaseStatus(0, ReviewStatus.TO_REVIEW, RehearsalState.SKIPPED, null), CaseStatus.initial(1)));
    CopilotTurn turn = turnWithFocus(CopilotTurnKind.REHEARSE, null);

    runner.run(session, turn);

    verify(teamScorer, times(1)).score(any(), any(), any(), any(), any());
    assertThat(meta(applied()).caseStatus().get(1).rehearsal()).isEqualTo(RehearsalState.DONE);
    assertThat(meta(applied()).caseStatus().get(0).rehearsal()).isEqualTo(RehearsalState.SKIPPED);
  }

  @Test
  void sinModeloDeCalibracionElEnsayoFallaConUnCodigoClaro() {
    when(teamScorer.score(any(), any(), any(), any(), any()))
        .thenThrow(new IllegalStateException("No hay modelo de calibración disponible"));
    CopilotSession session = session(CopilotStage.CASES, bundleWithCases(1), null, null);
    CopilotTurn turn = turnWithFocus(CopilotTurnKind.REHEARSE, "golden_cases[0]");

    var outcome = runner.run(session, turn);

    assertThat(outcome.succeeded()).isFalse();
    assertThat(outcome.errorCode()).isEqualTo(CopilotTurnTask.PROVIDER_UNAVAILABLE);
    verify(store, never()).applyTurnResult(any());
  }

  @Test
  void siLaRevisionCambiaYElBorradorNoSeReaplicaUnaVez() {
    CopilotSession session = session(CopilotStage.CASES, bundleWithCases(1), null, null);
    when(store.applyTurnResult(any())).thenReturn(new ApplyOutcome.RevisionConflict(5L),
        new ApplyOutcome.Applied(null, null));
    when(store.find(TestOrganization.ID, COURSE, SESSION)).thenReturn(Optional.of(session));
    CopilotTurn turn = turnWithFocus(CopilotTurnKind.REHEARSE, "golden_cases[0]");

    var outcome = runner.run(session, turn);

    assertThat(outcome.succeeded()).isTrue();
    verify(store, times(2)).applyTurnResult(any());
  }

  @Test
  void ensayoConAcuerdoGuardaElDetalleSinDiferencias() {
    when(teamScorer.score(any(), any(), any(), any(), any())).thenReturn(result(
        outcome("claridad", TeamResolution.AGREED, 70, null), outcome("autonomia", TeamResolution.AGREED, 40, null)));
    CopilotSession session = session(CopilotStage.REHEARSAL, bundleWithCases(1), null, null);

    runner.run(session, turnWithFocus(CopilotTurnKind.REHEARSE, "golden_cases[0]"));

    CaseStatus status = meta(applied()).caseStatus().get(0);
    assertThat(status.rehearsalScores()).containsEntry("claridad", 70).containsEntry("autonomia", 40);
    assertThat(status.teamRehearsal().path("has_differences").asBoolean()).isFalse();
    assertThat(status.teamRehearsal().path("dimensions").get(0).path("outcome").asText()).isEqualTo("AGREED");
  }

  @Test
  void ensayoConArbitroGuardaElLadoElegidoYLaNotaFinalDeEseLado() {
    var chosen = new ArbiterReading(ArbiterReading.CHOSEN, ArbiterSide.B, "R3", null);
    when(teamScorer.score(any(), any(), any(), any(), any())).thenReturn(result(
        outcome("claridad", TeamResolution.ARBITER_B, 80, chosen), outcome("autonomia", TeamResolution.AGREED, 40, null)));
    CopilotSession session = session(CopilotStage.REHEARSAL, bundleWithCases(1), null, null);

    runner.run(session, turnWithFocus(CopilotTurnKind.REHEARSE, "golden_cases[0]"));

    CaseStatus status = meta(applied()).caseStatus().get(0);
    assertThat(status.rehearsalScores()).containsEntry("claridad", 80);
    JsonNode claridad = status.teamRehearsal().path("dimensions").get(0);
    assertThat(status.teamRehearsal().path("has_differences").asBoolean()).isTrue();
    assertThat(claridad.path("outcome").asText()).isEqualTo("ARBITER_RESOLVED");
    assertThat(claridad.path("chosen").asText()).isEqualTo("SECONDARY");
    assertThat(claridad.path("rule").asText()).isEqualTo("R3");
    assertThat(claridad.path("final").asInt()).isEqualTo(80);
  }

  @Test
  void ensayoConDudaOmiteElCriterioDeLasNotasYLoMarcaEnElDetalle() {
    var doubt = new ArbiterReading(ArbiterReading.DOUBT, null, null, "duda");
    when(teamScorer.score(any(), any(), any(), any(), any())).thenReturn(result(
        outcome("claridad", TeamResolution.DOUBT, null, doubt), outcome("autonomia", TeamResolution.AGREED, 40, null)));
    CopilotSession session = session(CopilotStage.REHEARSAL, bundleWithCases(1), null, null);

    runner.run(session, turnWithFocus(CopilotTurnKind.REHEARSE, "golden_cases[0]"));

    CaseStatus status = meta(applied()).caseStatus().get(0);
    assertThat(status.rehearsalScores()).containsOnlyKeys("autonomia");
    JsonNode claridad = status.teamRehearsal().path("dimensions").get(0);
    assertThat(claridad.path("outcome").asText()).isEqualTo("DOUBT");
    assertThat(claridad.has("final")).isFalse();
  }

  @Test
  void ensayoSinEquipoCompletoGuardaSoloLasNotasSinDetalle() {
    CopilotSession session = session(CopilotStage.REHEARSAL, bundleWithCases(1), null, null);

    runner.run(session, turnWithFocus(CopilotTurnKind.REHEARSE, "golden_cases[0]"));

    CaseStatus status = meta(applied()).caseStatus().get(0);
    assertThat(status.rehearsal()).isEqualTo(RehearsalState.DONE);
    assertThat(status.teamRehearsal()).isNull();
  }

  @Test
  void elEnsayoReservaLaCuotaDelTurnoYLaLiquidaConLoGastado() {
    var reservation = new ProposedCaseTeamScorer.Reservation(UUID.randomUUID());
    when(teamScorer.reserve(any(), any(), org.mockito.ArgumentMatchers.anyInt())).thenReturn(reservation);
    when(teamScorer.score(any(), any(), any(), any(), any())).thenReturn(new ProposedCaseTeamScorer.Result(
        Map.of("claridad", 70, "autonomia", 40), List.of(), new GatewayBudgetPort.Usage(6, 1000L, 0.06)));
    CopilotSession session = session(CopilotStage.REHEARSAL, bundleWithCases(2), null, null);

    runner.run(session, turnWithFocus(CopilotTurnKind.REHEARSE, null));

    verify(teamScorer).reserve(TURN, COURSE, 2);
    verify(teamScorer).settle(reservation, 12, 2000L);
  }

  @Test
  void siLaCuotaNoAlcanzaElEnsayoFallaConElCodigoDeCuotaYNoPuntua() {
    when(teamScorer.reserve(any(), any(), org.mockito.ArgumentMatchers.anyInt()))
        .thenThrow(new ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException(
            ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction.EVALUATOR, "tope"));
    CopilotSession session = session(CopilotStage.REHEARSAL, bundleWithCases(1), null, null);

    var outcome = runner.run(session, turnWithFocus(CopilotTurnKind.REHEARSE, null));

    assertThat(outcome.succeeded()).isFalse();
    assertThat(outcome.errorCode()).isEqualTo(CopilotTurnTask.QUOTA_EXCEEDED);
    verify(teamScorer, never()).score(any(), any(), any(), any(), any());
  }

  @Test
  void unaSkillQueNoSePuedeResolverFallaConCopilotValidationAntesDePuntuar() {
    when(setup.of(any())).thenThrow(new CopilotRehearsalSetup.SetupException("sin versión publicada"));
    CopilotSession session = session(CopilotStage.REHEARSAL, bundleWithCases(1), null, null);

    var outcome = runner.run(session, turnWithFocus(CopilotTurnKind.REHEARSE, null));

    assertThat(outcome.errorCode()).isEqualTo("COPILOT_VALIDATION");
    verify(teamScorer, never()).score(any(), any(), any(), any(), any());
  }

  private static ProposedCaseTeamScorer.Result result(TeamDimensionOutcome... outcomes) {
    var list = List.of(outcomes);
    Map<String, Integer> scores = new java.util.LinkedHashMap<>();
    list.forEach(o -> scores.put(o.dimension(), o.score() == null ? o.a().score() : o.score()));
    return new ProposedCaseTeamScorer.Result(scores, list);
  }

  private static TeamDimensionOutcome outcome(String key, TeamResolution resolution, Integer score,
      ArbiterReading arbiter) {
    var a = new MemberReading(EvaluationLevel.LOW, 40, 0, "a");
    var b = new MemberReading(EvaluationLevel.HIGH, 80, 0, "b");
    return new TeamDimensionOutcome(key, resolution, EvaluationLevel.LOW, score, a, b, arbiter, null);
  }

  private ApplyTurnResult applied() {
    ArgumentCaptor<ApplyTurnResult> captor = ArgumentCaptor.forClass(ApplyTurnResult.class);
    verify(store, org.mockito.Mockito.atLeastOnce()).applyTurnResult(captor.capture());
    return captor.getValue();
  }

  private CopilotDraftMeta meta(ApplyTurnResult saved) {
    return CopilotDraftJson.metaOf(saved.draftMeta());
  }

  private ModelInvocationResult reply(String text) {
    return new ModelInvocationResult(text, "fake", "fake-calibration-copilot", 1, 1, null, null, null, null, null,
        null, null, null);
  }

  private CopilotSession session(CopilotStage stage, ObjectNode bundleDraft, UUID challenge, CopilotDraftMeta meta) {
    JsonNode draftMeta = CopilotDraftJson.toJson(meta == null ? CopilotDraftMeta.empty() : meta, null, List.of());
    return new CopilotSession(SESSION, TestOrganization.ID, COURSE, challenge, TEACHER, stage, bundleDraft,
        draftMeta, 4, 2, NOW, NOW, NOW.plusSeconds(86_400L * 30));
  }

  private CopilotDraftMeta meta(CaseStatus... statuses) {
    return new CopilotDraftMeta(List.of(statuses), CopilotDraftMeta.SkillsDecision.PENDING, false, false, List.of());
  }

  private CopilotTurn turn(CopilotTurnKind kind, JsonNode patch) {
    return new CopilotTurn(TURN, SESSION, TestOrganization.ID, COURSE, 3, CopilotAuthor.TEACHER, kind, null, patch,
        null, null, CopilotTurnStatus.RUNNING, null, null, null, null, null, null, NOW, NOW);
  }

  private CopilotTurn turnWithFocus(CopilotTurnKind kind, String focus) {
    return new CopilotTurn(TURN, SESSION, TestOrganization.ID, COURSE, 3, CopilotAuthor.TEACHER, kind, null, null,
        null, focus, CopilotTurnStatus.RUNNING, null, null, null, null, null, null, NOW, NOW);
  }

  @SafeVarargs
  private JsonNode requestPatch(Map<String, Integer>... targets) {
    ObjectNode op = mapper.createObjectNode().put("op", "request_cases");
    var cases = op.putArray("cases");
    for (Map<String, Integer> target : targets) {
      var values = cases.addObject().putObject("targets");
      target.forEach(values::put);
    }
    return mapper.createArrayNode().add(op);
  }

  private ObjectNode bundle(int cases) {
    return bundleWithCases(cases);
  }

  private ObjectNode bundleWithStatement(String statement) {
    ObjectNode bundle = bundleWithCases(0);
    bundle.putObject("context").put("statement", statement);
    return bundle;
  }

  /** Niveles bajo, medio y alto de una dimensión, con la nota de referencia que pone el código. */
  private static void levels(ObjectNode dimension, String key) {
    ObjectNode levels = dimension.putObject("levels");
    levels.putObject("low").put("behavior", key + " conducta baja").put("example", "Ejemplo bajo")
        .put("reference_score", 25);
    levels.putObject("medium").put("behavior", key + " conducta media").put("example", "Ejemplo medio")
        .put("reference_score", 60);
    levels.putObject("high").put("behavior", key + " conducta alta").put("example", "Ejemplo alto")
        .put("reference_score", 90);
  }

  /** Borrador con dos dimensiones y {@code cases} casos ya escritos con su referencia. */
  private ObjectNode bundleWithCases(int cases) {
    ObjectNode bundle = mapper.createObjectNode();
    bundle.put("schema_version", 2);
    bundle.put("kind", "COURSE");
    var dimensions = bundle.putArray("dimensions");
    levels(dimensions.addObject().put("key", "claridad").put("name", "Claridad").put("weight", 60)
        .put("description", "Explica con claridad."), "claridad");
    levels(dimensions.addObject().put("key", "autonomia").put("name", "Autonomía").put("weight", 40)
        .put("description", "Trabaja solo."), "autonomia");
    var golden = bundle.putArray("golden_cases");
    for (int i = 0; i < cases; i++) {
      var item = golden.addObject();
      item.putArray("transcript").addObject().put("role", "STUDENT").put("content", "Hola.");
      item.putObject("reference_scores").put("claridad", 80).put("autonomia", 30);
    }
    return bundle;
  }
}
