package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunView;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.ChallengeSubcalibrationService;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Las rutas de la calibración propia exigen docente del curso y usan el evaluador del curso. */
class ChallengeSubcalibrationControllerTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID CHALLENGE = UUID.randomUUID();
  private static final UUID RUN = UUID.randomUUID();
  private static final CallerIdentity TEACHER = CallerIdentity.ofUser(UUID.randomUUID(), "req", null);

  private final ChallengeSubcalibrationService service = mock(ChallengeSubcalibrationService.class);
  private final GoldenSetAuthorization identity = mock(GoldenSetAuthorization.class);
  private final CourseAuthorization courses = mock(CourseAuthorization.class);
  private final ChallengeSubcalibrationController controller =
      new ChallengeSubcalibrationController(service, identity, courses);

  @Test
  void theOwnRunNeedsATeacherWhoCanEditTheCourseAndReturns202() {
    when(identity.requirePermittedUser()).thenReturn(TEACHER);
    when(service.start(any())).thenReturn(new CalibrationRunView(new CalibrationRunView.Identity(RUN, COURSE, "COURSE"),
        new CalibrationRunView.Progress("QUEUED", 0), new CalibrationRunView.Targets(null, null, null),
        new CalibrationRunView.Metrics(null, null),
        new CalibrationRunView.Audit("MANUAL", Instant.now(), null, null, null, null)));

    var response = controller.run(COURSE, CHALLENGE, UUID.randomUUID());

    assertThat(response.getStatusCode().value()).isEqualTo(202);
    verify(courses).requireCourseMutation(COURSE, TEACHER);
    verify(service).start(argThat(start -> CHALLENGE.equals(start.challengeId())));
  }

  @Test
  void activatingAndInheritingAnswerWhichCalibrationGoverns() {
    when(identity.requirePermittedUser()).thenReturn(TEACHER);
    when(service.governing(COURSE, CHALLENGE)).thenReturn(
        new ChallengeSubcalibrationService.Governing(ChallengeSubcalibrationService.Source.CHALLENGE, RUN));

    var activated = controller.activate(COURSE, CHALLENGE, new ChallengeSubcalibrationController.ActivationRequest(RUN));
    var inherited = controller.inherit(COURSE, CHALLENGE);

    assertThat(activated).isEqualTo(new ChallengeSubcalibrationController.GoverningResponse("CHALLENGE", RUN));
    assertThat(inherited.source()).isEqualTo("CHALLENGE");
    verify(service).activate(COURSE, CHALLENGE, RUN, TEACHER);
    verify(service).inherit(COURSE, CHALLENGE, TEACHER);
    // Activar y heredar responden con la calibración vigente, que también lee un docente.
    verify(courses, org.mockito.Mockito.times(2)).requireCourseTeacher(COURSE, TEACHER);
  }
}
