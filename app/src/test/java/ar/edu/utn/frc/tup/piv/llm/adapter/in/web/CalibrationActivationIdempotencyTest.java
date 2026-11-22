package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.CalibrationActivationController.ActivationInput;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationIdempotencyPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationActivationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationVerificationIdempotency;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseEvaluationStatusService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Un doble clic en "Activar" con la misma clave no activa la calibración dos veces. */
class CalibrationActivationIdempotencyTest {
  private final UUID courseId = UUID.randomUUID();
  private final UUID runId = UUID.randomUUID();
  private final UUID key = UUID.randomUUID();
  private final CallerIdentity actor = new CallerIdentity("svc", UUID.randomUUID(), "req-1", null);

  @Test
  void replayAnswersWithoutActivatingAgain() {
    VerificationIdempotencyPort registry = mock(VerificationIdempotencyPort.class);
    CalibrationActivationService activation = mock(CalibrationActivationService.class);
    CourseEvaluationStatusService status = mock(CourseEvaluationStatusService.class);
    when(registry.replay(any(), any(), any(), any())).thenReturn(Optional.of(
        new ObjectMapper().createObjectNode()
            .put("course_id", courseId.toString())
            .put("calibration_run_id", runId.toString())));
    var controller = controller(registry, activation, status);

    var response = controller.activate(courseId, runId,
        new ActivationInput("token", Set.of()), key);

    org.junit.jupiter.api.Assertions.assertEquals(runId, response.getBody().calibrationRunId());
    verifyNoInteractions(activation);
    verifyNoInteractions(status);
  }

  @Test
  void failedActivationReleasesTheKeySoItCanBeRetried() {
    VerificationIdempotencyPort registry = mock(VerificationIdempotencyPort.class);
    CalibrationActivationService activation = mock(CalibrationActivationService.class);
    when(registry.replay(any(), any(), any(), any())).thenReturn(Optional.empty());
    org.mockito.Mockito.doThrow(new IllegalStateException("sin cambios"))
        .when(activation).activateAndMigrate(any(), any(), any(), any(), any());
    var controller = controller(registry, activation, mock(CourseEvaluationStatusService.class));

    assertThrows(IllegalStateException.class,
        () -> controller.activate(courseId, runId, new ActivationInput("token", Set.of()), key));

    verify(registry).release("CALIBRATION_ACTIVATE", actor, key);
    verify(registry, never()).complete(any(), any(), any(), any(), any());
  }

  private CalibrationActivationController controller(VerificationIdempotencyPort registry,
      CalibrationActivationService activation, CourseEvaluationStatusService status) {
    GoldenSetAuthorization identity = mock(GoldenSetAuthorization.class);
    CourseAuthorization courses = mock(CourseAuthorization.class);
    when(identity.requirePermittedUserOrService()).thenReturn(actor);
    var controller = new CalibrationActivationController(
        mock(ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationActivationPreviewService.class),
        mock(ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationMigrationConfirmation.class),
        activation, status, identity, courses);
    controller.setIdempotency(new CalibrationVerificationIdempotency(registry, new ObjectMapper()));
    return controller;
  }
}
