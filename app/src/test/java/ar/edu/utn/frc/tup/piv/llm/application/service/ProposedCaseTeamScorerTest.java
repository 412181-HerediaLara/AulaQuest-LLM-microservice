package ar.edu.utn.frc.tup.piv.llm.application.service;

import static ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringFixtures.dimension;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.CalibrationInferencePolicy;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationCredential;
import org.mockito.ArgumentCaptor;
import ar.edu.utn.frc.tup.piv.llm.domain.gateway.BudgetReservation;
import ar.edu.utn.frc.tup.piv.llm.application.skill.SkillSnapshotAssembler;
import ar.edu.utn.frc.tup.piv.llm.application.skill.CalibrationSkillProfileSnapshotService;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillVersionPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EffectiveProfileSnapshotPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorRulesPort;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationModelCapabilities;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationProviderReply;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationRepetitionProperties;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationTimingProperties;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftRunPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftRunPort.DeploymentTarget;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationProviderPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ProposedGoldenCase.Turn;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.TeamResolution;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** El ensayo del copiloto usa el equipo de la calibración: A, B y el árbitro asignados al curso. */
class ProposedCaseTeamScorerTest {
  private static final List<Turn> TRANSCRIPT =
      List.of(new Turn("STUDENT", "no sé"), new Turn("TUTOR", "¿qué probaste?"));
  private static final UUID COURSE = UUID.fromString("534177d8-0000-4000-8000-000000000001");
  private static final UUID MODEL_A = UUID.fromString("00000000-0000-4000-8000-0000000000aa");
  private static final UUID MODEL_B = UUID.fromString("00000000-0000-4000-8000-0000000000bb");
  private static final UUID MODEL_ARBITER = UUID.fromString("00000000-0000-4000-8000-0000000000dd");
  private static final UUID KEY = UUID.fromString("00000000-0000-4000-8000-0000000000cc");
  // Sin cita del turno del alumno no hay nivel (team-1.0).
  private static final String CITATION = "\"citation\":{\"turn\":0,\"text\":\"no sé\"}";
  private static final String SOLO_A = "{\"schemaVersion\":\"1.0\",\"scores\":"
      + "[{\"unitId\":\"autonomia\",\"score\":20},{\"unitId\":\"claridad\",\"score\":35}]}";

  private final CalibrationProviderPort provider = mock(CalibrationProviderPort.class);
  private final CalibrationCredentialPort credentials = mock(CalibrationCredentialPort.class);
  private final ModelDeploymentPort deployments = mock(ModelDeploymentPort.class);
  private final CalibrationDraftRunPort targets = mock(CalibrationDraftRunPort.class);
  private final CalibrationTeamResolver resolver = mock(CalibrationTeamResolver.class);
  private final GatewayBudgetPort budget = mock(GatewayBudgetPort.class);
  private final EffectiveProfileSnapshotPort snapshots = mock(EffectiveProfileSnapshotPort.class);
  private final CalibrationCredential active = new CalibrationCredential(
      new CalibrationCredential.Identity(KEY, "groq", "Groq"),
      new CalibrationCredential.Secrets(new byte[0], new byte[0], "****"),
      new CalibrationCredential.Status(Map.of(), "ACTIVE", Instant.EPOCH));
  private final CalibrationModelCapabilities capabilities = new CalibrationModelCapabilities(
      new CalibrationModelCapabilities.Inference(true, true, false, false),
      new CalibrationModelCapabilities.Features(false, false, false, false));
  private final ObjectMapper mapper = new ObjectMapper();
  private ProposedCaseTeamScorer team;

  @BeforeEach
  void wiring() {
    var policy = new CalibrationInferencePolicy(new CalibrationRepetitionProperties(3));
    var single = new ProposedCaseScorer(provider, credentials, deployments, policy, targets, mapper);
    var dependencies = new CalibrationExecutorDependencies(mapper, policy, null, budget, null,
        new CalibrationRepetitionProperties(3), CalibrationTimingProperties.defaults(), Clock.systemUTC());
    var profiles = new CalibrationSkillProfileSnapshotService(mock(SkillVersionPort.class),
        mock(SkillSnapshotAssembler.class), new EffectiveProfileCompiler(snapshots), mapper);
    team = new ProposedCaseTeamScorer(single, resolver, provider, credentials, dependencies, profiles, mapper);
    when(targets.calibrationTarget()).thenReturn(Optional.of(new DeploymentTarget(MODEL_A)));
    when(targets.courseEvaluator(any())).thenReturn(Optional.empty());
    when(deployments.byId(MODEL_A))
        .thenReturn(Optional.of(new ModelDeploymentSummary(MODEL_A, "groq", "qwen", "1", "enabled")));
    when(deployments.credentialOf(MODEL_A)).thenReturn(Optional.of(KEY));
    when(credentials.get(KEY)).thenReturn(Optional.of(active));
    when(provider.capabilitiesFor("groq", "qwen")).thenReturn(capabilities);
  }

  @AfterEach
  void release() {
    team.shutdown();
  }

  private CalibrationTeam completeTeam() {
    return new CalibrationTeam(member(MODEL_B), member(MODEL_ARBITER));
  }

  private CalibrationTeam.Member member(UUID deployment) {
    return new CalibrationTeam.Member(deployment, active, "groq", "qwen", "1", capabilities);
  }

  private static String reading(String level, int claridad, int autonomia) {
    return "{\"schemaVersion\":\"team-1.0\",\"dimensions\":["
        + "{\"unitId\":\"autonomia\",\"level\":\"MEDIUM\",\"score\":" + autonomia + "," + CITATION + "},"
        + "{\"unitId\":\"claridad\",\"level\":\"" + level + "\",\"score\":" + claridad + "," + CITATION + "}]}";
  }

  private void answer(UUID deployment, String text) {
    doAnswer(call -> new CalibrationProviderReply(text, 10, 5, null, null, null))
        .when(provider).invoke(eq(deployment), any(), any());
  }

  private ProposedCaseTeamScorer.Result rehearse() {
    return rehearse(ProposedCaseTeamScorer.Package.NONE);
  }

  private ProposedCaseTeamScorer.Result rehearse(ProposedCaseTeamScorer.Package extras) {
    return AiCallScope.with(new AiCallAttribution(AiCallDomain.GENERATOR, COURSE, null),
        () -> team.score(List.of(dimension("autonomia", 60), dimension("claridad", 40)), "Sumá una lista",
            TRANSCRIPT, "Priorizar autonomía", extras));
  }

  @Test
  void conAcuerdoNoLlamaAlArbitroYLaNotaEsLaComun() {
    when(resolver.resolve(COURSE)).thenReturn(completeTeam());
    answer(MODEL_A, reading("MEDIUM", 60, 60));
    answer(MODEL_B, reading("MEDIUM", 62, 58));

    var result = rehearse();

    assertThat(result.outcomes()).extracting(o -> o.resolution()).containsOnly(TeamResolution.AGREED);
    assertThat(result.scores()).containsKeys("autonomia", "claridad");
    verify(provider, times(3)).invoke(eq(MODEL_A), any(), any());
    verify(provider, times(1)).invoke(eq(MODEL_B), any(), any());
    verify(provider, never()).invoke(eq(MODEL_ARBITER), any(), any());
  }

  @Test
  void conDesacuerdoDecideElArbitroYEligeUnLado() {
    when(resolver.resolve(COURSE)).thenReturn(completeTeam());
    answer(MODEL_A, reading("MEDIUM", 60, 60));
    answer(MODEL_B, reading("HIGH", 90, 60));
    answer(MODEL_ARBITER, "{\"schemaVersion\":\"arbiter-1.0\",\"decisions\":["
        + "{\"dimension\":\"claridad\",\"decision\":\"CHOSEN\",\"side\":\"B\",\"rule\":\"rubrica\",\"reason\":\"motivo de prueba\"}]}");

    var result = rehearse();

    var claridad = result.outcomes().stream().filter(o -> o.dimension().equals("claridad")).findFirst().orElseThrow();
    assertThat(claridad.resolution()).isEqualTo(TeamResolution.ARBITER_B);
    assertThat(claridad.score()).isEqualTo(90);
    assertThat(claridad.arbiter().rule()).isEqualTo("rubrica");
    verify(provider, times(1)).invoke(eq(MODEL_ARBITER), any(), any());
  }

  @Test
  void siElArbitroDeclaraDudaElCriterioQuedaEnDuda() {
    when(resolver.resolve(COURSE)).thenReturn(completeTeam());
    answer(MODEL_A, reading("MEDIUM", 60, 60));
    answer(MODEL_B, reading("HIGH", 90, 60));
    answer(MODEL_ARBITER, "{\"schemaVersion\":\"arbiter-1.0\",\"decisions\":["
        + "{\"dimension\":\"claridad\",\"decision\":\"DOUBT\",\"reason\":\"no alcanza\"}]}");

    var result = rehearse();

    var claridad = result.outcomes().stream().filter(o -> o.dimension().equals("claridad")).findFirst().orElseThrow();
    assertThat(claridad.doubtful()).isTrue();
    assertThat(claridad.score()).isNull();
  }

  @Test
  void sinEquipoCompletoEnsayaConASoloYSinDetalle() {
    when(resolver.resolve(COURSE)).thenReturn(CalibrationTeam.NONE);
    answer(MODEL_A, SOLO_A);

    var result = rehearse();

    assertThat(result.outcomes()).isEmpty();
    assertThat(result.scores()).isEqualTo(Map.of("autonomia", 20, "claridad", 35));
    verify(provider, never()).invoke(eq(MODEL_B), any(), any());
  }

  @Test
  void elPerfilLlevaLasSkillsLasReglasYElPromptDocenteSinGuardarNada() {
    when(resolver.resolve(COURSE)).thenReturn(completeTeam());
    answer(MODEL_A, reading("MEDIUM", 60, 60));
    answer(MODEL_B, reading("MEDIUM", 60, 60));
    var rule = new CourseEvaluatorRulesPort.FrozenRule(UUID.randomUUID(), "claridad", "Premiar la pregunta precisa");
    var skill = new CalibrationSkillProfileSnapshotService.PreviewSkill(null, "tutoria", 0, "Tutoría",
        "# Tutoría\nNo des la solución.");

    rehearse(new ProposedCaseTeamScorer.Package(null, List.of(skill), List.of(rule)));

    var prompt = ArgumentCaptor.forClass(CalibrationProviderInvocation.class);
    verify(provider, times(3)).invoke(eq(MODEL_A), any(), prompt.capture());
    assertThat(prompt.getAllValues()).allSatisfy(invocation -> assertThat(invocation.prompt())
        .contains("No des la solución.").contains("Premiar la pregunta precisa")
        .contains("docente:" + rule.id()).contains("Priorizar autonomía"));
    verify(snapshots, never()).save(any(), any(), any(), any());
  }

  @Test
  void reservaLaCuotaDelPeorCasoPorCasoYLiquidaLoGastado() {
    var turn = UUID.randomUUID();
    var reservationId = UUID.randomUUID();
    when(budget.reserve(any())).thenReturn(new BudgetReservation(reservationId, null, null, null, null, COURSE,
        BudgetReservation.Status.HELD, 0, 0L, 0.0, null, null));

    var reservation = team.reserve(turn, COURSE, 4);
    team.settle(reservation, 17, 900L);

    var request = ArgumentCaptor.forClass(GatewayBudgetPort.ReservationRequest.class);
    verify(budget).reserve(request.capture());
    assertThat(request.getValue().calls()).isEqualTo(4 * team.maxCallsPerCase());
    assertThat(request.getValue().calibrationRunId()).isEqualTo(turn);
    verify(budget).consume(eq(reservationId), eq(new GatewayBudgetPort.Usage(17, 900L,
        CalibrationQuotaReservation.costOf(17))));
  }

  @Test
  void elPeorCasoPorCasoSumaLasRepeticionesDeAMasBYElArbitro() {
    assertThat(team.maxCallsPerCase()).isEqualTo(3 + ProposedCaseTeamScorer.TEAM_EXTRA_CALLS);
  }
}
