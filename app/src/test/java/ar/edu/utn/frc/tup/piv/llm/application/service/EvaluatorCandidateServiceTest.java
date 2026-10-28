package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunHistoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunHistoryPort.DeploymentResult;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort.CourseModelOption;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderAvailabilityPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** El docente ve solo modelos que sirven de Evaluador, con lo que ya pasó al calibrarlos. */
class EvaluatorCandidateServiceTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID VIEWER = UUID.randomUUID();
  private static final UUID FAILED = UUID.randomUUID();
  private static final UUID FRESH = UUID.randomUUID();
  private static final UUID EMBEDDING = UUID.randomUUID();
  private static final UUID NOT_INSTALLED = UUID.randomUUID();
  private static final UUID DECISION = UUID.randomUUID();

  private final ModelDeploymentPort deployments = mock(ModelDeploymentPort.class);
  private final CourseModelAssignmentPort assignments = mock(CourseModelAssignmentPort.class);
  private final ProviderAvailabilityPort providers = mock(ProviderAvailabilityPort.class);
  private final CalibrationRunHistoryPort history = mock(CalibrationRunHistoryPort.class);
  private final EvaluatorCandidateService service =
      new EvaluatorCandidateService(deployments, assignments, providers, history);

  private static CourseModelOption option(UUID id, String provider, String model, String kind) {
    return new CourseModelOption(new ModelDeploymentSummary(id, provider, model, "1", "ENABLED"), kind,
        UUID.randomUUID(), "key", "GLOBAL", false);
  }

  @Test
  void listsOnlyChatModelsOfInstalledProvidersWithTheirLastCalibration() {
    when(providers.isInstalled("openai")).thenReturn(true);
    when(providers.isInstalled("gone")).thenReturn(false);
    when(deployments.courseOptions(COURSE, VIEWER)).thenReturn(List.of(
        option(FAILED, "openai", "gpt-a", "chat"), option(FRESH, "openai", "gpt-b", "chat"),
        option(EMBEDDING, "openai", "embed", "embedding"), option(NOT_INSTALLED, "gone", "x", "chat"),
        option(DECISION, "openai", "jev", "decision")));
    when(assignments.find(COURSE, "evaluator")).thenReturn(Optional.of(
        new CourseModelAssignmentPort.Assignment(FAILED, List.of(), "PENDING_CALIBRATION")));
    var failed = new DeploymentResult(FAILED, "FAILED", new BigDecimal("7.2"), 14, null);
    when(history.lastResultsByDeployment(COURSE)).thenReturn(List.of(failed));

    var candidates = service.list(COURSE, VIEWER);

    assertThat(candidates).extracting(EvaluatorCandidateService.Candidate::deploymentId).containsExactly(FAILED, FRESH);
    assertThat(candidates.get(0).current()).isTrue();
    assertThat(candidates.get(0).lastCalibration()).isEqualTo(failed);
    assertThat(candidates.get(1).current()).isFalse();
    assertThat(candidates.get(1).lastCalibration()).isNull();
  }

  @Test
  void aCourseWithoutAnOwnEvaluatorHasNoCurrentCandidate() {
    when(providers.isInstalled("openai")).thenReturn(true);
    when(deployments.courseOptions(COURSE, VIEWER)).thenReturn(List.of(option(FRESH, "openai", "gpt-b", "chat")));
    when(assignments.find(COURSE, "evaluator")).thenReturn(Optional.empty());
    when(history.lastResultsByDeployment(COURSE)).thenReturn(List.of());

    assertThat(service.list(COURSE, VIEWER)).singleElement().satisfies(candidate -> {
      assertThat(candidate.current()).isFalse();
      assertThat(candidate.lastCalibration()).isNull();
    });
  }
}
