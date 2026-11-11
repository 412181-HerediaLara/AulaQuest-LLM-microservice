package ar.edu.utn.frc.tup.piv.llm.application.calibration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationModelChoicesService.Source;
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
  /** Modelo asignado al curso que no es candidato global. */
  private static final Candidate OWN = new Candidate(UUID.randomUUID(), "openai", "k3", "m3", null);

  private final CalibrationDraftRunPort runs = mock(CalibrationDraftRunPort.class);
  private final CalibrationModelChoicesService service = new CalibrationModelChoicesService(runs);

  private static CalibrationModelChoicesService.Model modelOf(Candidate c, Source source) {
    return new CalibrationModelChoicesService.Model(c.id(), c.providerKey(), c.credentialName(), c.modelId(),
        c.candidateSlot(), source);
  }

  private void candidates() {
    when(runs.candidates()).thenReturn(List.of(A, B));
    when(runs.courseEvaluator(COURSE)).thenReturn(Optional.empty());
    when(runs.activeEvaluator(COURSE)).thenReturn(Optional.empty());
    when(runs.calibrationTarget()).thenReturn(Optional.empty());
  }

  @Test
  void platformCandidatesAreListedWithoutLookingAtTheCourse() {
    candidates();

    assertThat(service.platformCandidateIds()).containsExactly(A.id(), B.id());
  }

  @Test
  void theDefaultIsTheEvaluatorOfTheCourseEvenIfThereIsAGlobalTarget() {
    candidates();
    when(runs.courseEvaluator(COURSE)).thenReturn(Optional.of(new DeploymentTarget(B.id())));
    when(runs.calibrationTarget()).thenReturn(Optional.of(new DeploymentTarget(A.id())));

    var choices = service.choices(COURSE);

    assertThat(choices.defaultDeploymentId()).isEqualTo(B.id());
    assertThat(choices.items()).containsExactly(modelOf(B, Source.COURSE_ASSIGNED), modelOf(A, Source.CANDIDATE));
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
    assertThat(choices.items()).containsExactly(modelOf(A, Source.CANDIDATE), modelOf(B, Source.CANDIDATE));
  }

  @Test
  void aCourseModelThatIsNotACandidateComesFirstWithItsSource() {
    candidates();
    when(runs.courseEvaluator(COURSE)).thenReturn(Optional.of(new DeploymentTarget(OWN.id())));
    when(runs.deployment(OWN.id())).thenReturn(Optional.of(OWN));

    var choices = service.choices(COURSE);

    assertThat(choices.items()).containsExactly(modelOf(OWN, Source.COURSE_ASSIGNED),
        modelOf(A, Source.CANDIDATE), modelOf(B, Source.CANDIDATE));
    assertThat(choices.offers(OWN.id())).isTrue();
    assertThat(choices.offers(UUID.randomUUID())).isFalse();
  }

  @Test
  void aPendingAssignmentIsListedLikeAnActiveOne() {
    // courseEvaluator devuelve el principal en cualquier estado de activación.
    candidates();
    when(runs.courseEvaluator(COURSE)).thenReturn(Optional.of(new DeploymentTarget(OWN.id())));
    when(runs.deployment(OWN.id())).thenReturn(Optional.of(OWN));
    when(runs.activeEvaluator(COURSE)).thenReturn(Optional.of(new DeploymentTarget(A.id())));

    assertThat(service.choices(COURSE).items()).extracting(CalibrationModelChoicesService.Model::source)
        .containsExactly(Source.COURSE_ASSIGNED, Source.PLATFORM_ACTIVE, Source.CANDIDATE);
  }

  @Test
  void theEvaluatorInUseGoesBeforeTheCandidatesWithoutRepeating() {
    candidates();
    when(runs.activeEvaluator(COURSE)).thenReturn(Optional.of(new DeploymentTarget(B.id())));

    assertThat(service.choices(COURSE).items())
        .containsExactly(modelOf(B, Source.PLATFORM_ACTIVE), modelOf(A, Source.CANDIDATE));
  }

  @Test
  void anIdThatIsCourseAssignedAndActiveKeepsTheHigherPriority() {
    candidates();
    when(runs.courseEvaluator(COURSE)).thenReturn(Optional.of(new DeploymentTarget(A.id())));
    when(runs.activeEvaluator(COURSE)).thenReturn(Optional.of(new DeploymentTarget(A.id())));

    assertThat(service.choices(COURSE).items())
        .containsExactly(modelOf(A, Source.COURSE_ASSIGNED), modelOf(B, Source.CANDIDATE));
  }

  @Test
  void withoutCandidatesTheCourseModelIsTheOnlyOne() {
    when(runs.candidates()).thenReturn(List.of());
    when(runs.courseEvaluator(COURSE)).thenReturn(Optional.of(new DeploymentTarget(OWN.id())));
    when(runs.activeEvaluator(COURSE)).thenReturn(Optional.empty());
    when(runs.calibrationTarget()).thenReturn(Optional.empty());
    when(runs.deployment(OWN.id())).thenReturn(Optional.of(OWN));

    assertThat(service.choices(COURSE).items()).containsExactly(modelOf(OWN, Source.COURSE_ASSIGNED));
  }

  @Test
  void aCourseModelThatNoLongerExistsIsSkipped() {
    candidates();
    when(runs.courseEvaluator(COURSE)).thenReturn(Optional.of(new DeploymentTarget(OWN.id())));
    when(runs.deployment(OWN.id())).thenReturn(Optional.empty());

    assertThat(service.choices(COURSE).items())
        .containsExactly(modelOf(A, Source.CANDIDATE), modelOf(B, Source.CANDIDATE));
  }
}
