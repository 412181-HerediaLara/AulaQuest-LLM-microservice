package ar.edu.utn.frc.tup.piv.llm.application.service;

import static ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringFixtures.dimension;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.CalibrationInferencePolicy;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationCredential;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationModelCapabilities;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationProviderReply;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftRunPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftRunPort.DeploymentTarget;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationProviderPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidAuthoringOutputException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ProposedGoldenCase.Turn;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** La nota sugerida sale del modelo que la calibración mide, con sus ajustes y su contrato. */
class ProposedCaseScorerTest {
  private static final List<Turn> TRANSCRIPT =
      List.of(new Turn("STUDENT", "no sé"), new Turn("TUTOR", "¿qué probaste?"));
  private static final UUID COURSE = UUID.fromString("534177d8-0000-4000-8000-000000000001");
  private static final UUID PLATFORM_MODEL = UUID.fromString("00000000-0000-4000-8000-0000000000aa");
  private static final UUID COURSE_MODEL = UUID.fromString("00000000-0000-4000-8000-0000000000bb");
  private static final UUID KEY = UUID.fromString("00000000-0000-4000-8000-0000000000cc");
  private static final String BOTH = "[{\"unitId\":\"autonomia\",\"score\":20},{\"unitId\":\"claridad\",\"score\":35}]";

  private final CalibrationProviderPort provider = mock(CalibrationProviderPort.class);
  private final CalibrationCredentialPort credentials = mock(CalibrationCredentialPort.class);
  private final ModelDeploymentPort deployments = mock(ModelDeploymentPort.class);
  private final CalibrationDraftRunPort targets = mock(CalibrationDraftRunPort.class);
  private final CalibrationCredential active = credential("ACTIVE");
  private final ProposedCaseScorer scorer = new ProposedCaseScorer(provider, credentials, deployments,
      new CalibrationInferencePolicy(2048), targets, new ObjectMapper());

  @BeforeEach
  void platformModel() {
    when(targets.calibrationTarget()).thenReturn(Optional.of(new DeploymentTarget(PLATFORM_MODEL)));
    when(targets.courseEvaluator(any())).thenReturn(Optional.empty());
    for (UUID id : List.of(PLATFORM_MODEL, COURSE_MODEL)) {
      when(deployments.byId(id)).thenReturn(Optional.of(new ModelDeploymentSummary(id, "groq", "qwen", "1", "enabled")));
      when(deployments.credentialOf(id)).thenReturn(Optional.of(KEY));
    }
    when(credentials.get(KEY)).thenReturn(Optional.of(active));
    when(provider.capabilitiesFor("groq", "qwen")).thenReturn(new CalibrationModelCapabilities(
        new CalibrationModelCapabilities.Inference(true, true, false, false),
        new CalibrationModelCapabilities.Features(false, false, false, false)));
  }

  private static CalibrationCredential credential(String state) {
    return new CalibrationCredential(new CalibrationCredential.Identity(KEY, "groq", "Groq"),
        new CalibrationCredential.Secrets(new byte[0], new byte[0], "****"),
        new CalibrationCredential.Status(Map.of(), state, Instant.EPOCH));
  }

  private void answer(String scores) {
    doAnswer(call -> new CalibrationProviderReply("{\"schemaVersion\":\"1.0\",\"scores\":" + scores + "}", 10, 5, null))
        .when(provider).invoke(any(), any(), any());
  }

  private Map<String, Integer> inCourse() {
    return AiCallScope.with(new AiCallAttribution(AiCallDomain.GENERATOR, COURSE, null),
        () -> scorer.score(List.of(dimension("autonomia", 60), dimension("claridad", 40)), "Sumá una lista",
            TRANSCRIPT, "Priorizar autonomía"));
  }

  @Test
  void aDraftWithoutAnchorsScoresWithTheSameModelButWithoutTheAnchorsLine() {
    answer(BOTH);
    var draft = List.of(
        new ProposedCaseScorer.DraftDimension("autonomia", "Nombre autonomia", new BigDecimal("60"),
            "Qué evalúa autonomia"),
        new ProposedCaseScorer.DraftDimension("claridad", "Nombre claridad", new BigDecimal("40"),
            "Qué evalúa claridad"));

    Map<String, Integer> scores = AiCallScope.with(new AiCallAttribution(AiCallDomain.GENERATOR, COURSE, null),
        () -> scorer.scoreDraft(draft, "Sumá una lista", TRANSCRIPT, "Priorizar autonomía"));

    assertThat(scores).isEqualTo(Map.of("autonomia", 20, "claridad", 35));
    var invocation = ArgumentCaptor.forClass(CalibrationProviderInvocation.class);
    verify(provider).invoke(eq(PLATFORM_MODEL), same(active), invocation.capture());
    assertThat(invocation.getValue().prompt())
        .contains("autonomia (Nombre autonomia, peso 60): Qué evalúa autonomia")
        .contains("claridad (Nombre claridad, peso 40): Qué evalúa claridad")
        .doesNotContain("Anclas");
  }

  @Test
  void scoresLikeTheCalibrationRunWithTheSameModelPromptAndSettings() {
    answer(BOTH);

    assertThat(inCourse()).isEqualTo(Map.of("autonomia", 20, "claridad", 35));
    var invocation = ArgumentCaptor.forClass(CalibrationProviderInvocation.class);
    verify(provider).invoke(eq(PLATFORM_MODEL), same(active), invocation.capture());
    assertThat(invocation.getValue().modelId()).isEqualTo("qwen");
    assertThat(invocation.getValue().settings().temperature()).isZero();
    assertThat(invocation.getValue().settings().seed()).isZero();
    assertThat(invocation.getValue().prompt())
        .contains("autonomia (Nombre autonomia, peso 60): Qué evalúa autonomia Anclas: ")
        .contains("claridad (Nombre claridad, peso 40)")
        .contains("\nINSTRUCCIONES DOCENTE:\nPriorizar autonomía\n")
        .contains("Sumá una lista").contains("no sé").contains("¿qué probaste?")
        .doesNotContain("profileHash");
    verify(credentials).recordUsage(PLATFORM_MODEL, "EVALUATION", 10, 5);
  }

  @Test
  void theCourseEvaluatorWinsOverThePlatformModelLikeTheDraftRun() {
    when(targets.courseEvaluator(COURSE)).thenReturn(Optional.of(new DeploymentTarget(COURSE_MODEL)));
    answer(BOTH);

    inCourse();

    verify(provider).invoke(eq(COURSE_MODEL), any(), any());
  }

  @Test
  void withoutACourseInScopeThePlatformModelScores() {
    answer("[{\"unitId\":\"autonomia\",\"score\":100}]");

    scorer.score(List.of(dimension("autonomia", 100)), "x", TRANSCRIPT, "Priorizar autonomía");

    verify(targets, never()).courseEvaluator(any());
    verify(provider).invoke(eq(PLATFORM_MODEL), any(), any());
  }

  @Test
  void withoutAUsableCalibrationModelThereIsNothingToScoreWith() {
    when(credentials.get(KEY)).thenReturn(Optional.of(credential("REVOKED")));
    assertThatThrownBy(this::inCourse).isInstanceOf(IllegalStateException.class);

    when(deployments.byId(PLATFORM_MODEL)).thenReturn(Optional.empty());
    assertThatThrownBy(this::inCourse).isInstanceOf(IllegalStateException.class);

    when(targets.calibrationTarget()).thenReturn(Optional.empty());
    assertThatThrownBy(this::inCourse).isInstanceOf(IllegalStateException.class);
    verify(provider, never()).invoke(any(), any(), any());
  }

  @Test
  void aResponseThatDoesNotFollowTheContractIsInvalidOutput() {
    answer("[{\"unitId\":\"autonomia\",\"score\":20}]");
    assertThatThrownBy(this::inCourse).isInstanceOf(InvalidAuthoringOutputException.class);

    answer("[{\"unitId\":\"autonomia\",\"score\":120},{\"unitId\":\"claridad\",\"score\":35}]");
    assertThatThrownBy(this::inCourse).isInstanceOf(InvalidAuthoringOutputException.class);
  }

  @Test
  void aProviderFailureIsAModelFailureForTheCaller() {
    var failure = new ProviderException("PROVIDER_HTTP_429", "sin cupo");
    when(provider.invoke(any(), any(), any())).thenThrow(failure);

    assertThatThrownBy(this::inCourse).isInstanceOf(ModelUnavailableException.class).hasCause(failure);
  }

  @Test
  void anEmptyProviderResultIsAFailureNotAScore() {
    when(provider.invoke(any(), any(), any())).thenReturn(null);

    assertThatThrownBy(this::inCourse).isInstanceOf(IllegalStateException.class);
  }
}
