package ar.edu.utn.frc.tup.piv.llm.application.calibration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftRunPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftRunPort.Candidate;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftRunPort.DeploymentTarget;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Modelos elegibles y por defecto de la calibración de un curso. */
class CalibrationModelChoicesServiceTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final Candidate A = new Candidate(UUID.randomUUID(), "groq", "k1", "m1", 1);
  private static final Candidate B = new Candidate(UUID.randomUUID(), "gemini", "k2", "m2", 2);

  private final CalibrationDraftRunPort runs = mock(CalibrationDraftRunPort.class);
  private final CalibrationModelChoicesService service = new CalibrationModelChoicesService(runs);

  private static CalibrationModelChoicesService.Model modelOf(Candidate c) {
    return new CalibrationModelChoicesService.Model(c.id(), c.providerKey(), c.credentialName(), c.modelId(),
        c.candidateSlot());
  }

  private void candidates() {
    when(runs.candidates()).thenReturn(List.of(A, B));
    when(runs.courseEvaluator(COURSE)).thenReturn(Optional.empty());
    when(runs.calibrationTarget()).thenReturn(Optional.empty());
  }

  @Test
  void theDefaultIsTheEvaluatorOfTheCourseEvenIfThereIsAGlobalTarget() {
    candidates();
    when(runs.courseEvaluator(COURSE)).thenReturn(Optional.of(new DeploymentTarget(B.id())));
    when(runs.calibrationTarget()).thenReturn(Optional.of(new DeploymentTarget(A.id())));

    var choices = service.choices(COURSE);

    assertThat(choices.defaultDeploymentId()).isEqualTo(B.id());
    assertThat(choices.items()).containsExactly(modelOf(A), modelOf(B));
  }

  @Test
  void withoutACourseEvaluatorTheDefaultIsTheGlobalCalibrationTarget() {
    candidates();
    when(runs.calibrationTarget()).thenReturn(Optional.of(new DeploymentTarget(A.id())));

    assertThat(service.choices(COURSE).defaultDeploymentId()).isEqualTo(A.id());
  }

  @Test
  void withNeitherTheDefaultIsNullButTheCandidatesAreStillListed() {
    candidates();

    var choices = service.choices(COURSE);

    assertThat(choices.defaultDeploymentId()).isNull();
    assertThat(choices.items()).containsExactly(modelOf(A), modelOf(B));
  }
}
