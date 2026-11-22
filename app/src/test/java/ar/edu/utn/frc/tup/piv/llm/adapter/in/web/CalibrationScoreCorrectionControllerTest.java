package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.CalibrationScoreCorrectionController.BatchCase;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.CalibrationScoreCorrectionController.BatchReferenceScoresRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationIdempotencyPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationScoreCorrectionService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationScoreCorrectionService.Derived;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationVerificationIdempotency;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/** Idempotencia del lote de corrección de notas: la misma clave y el mismo cuerpo
 * no repiten el efecto, la misma clave con otro cuerpo se rechaza y un error de
 * negocio libera la clave. */
class CalibrationScoreCorrectionControllerTest {
  private final UUID courseId = UUID.randomUUID();
  private final UUID runId = UUID.randomUUID();
  private final UUID caseA = UUID.randomUUID();
  private final UUID caseB = UUID.randomUUID();
  private final UUID key = UUID.randomUUID();
  private final UUID actorId = UUID.randomUUID();
  private final CallerIdentity actor = new CallerIdentity("svc", actorId, "req-1", null);
  private final ObjectMapper json = new ObjectMapper();

  private CalibrationScoreCorrectionService service;
  private VerificationIdempotencyPort registry;
  private CalibrationScoreCorrectionController controller;

  @BeforeEach
  void setUp() {
    service = mock(CalibrationScoreCorrectionService.class);
    registry = mock(VerificationIdempotencyPort.class);
    GoldenSetAuthorization authorization = mock(GoldenSetAuthorization.class);
    CourseAuthorization courseAuthorization = mock(CourseAuthorization.class);
    when(authorization.requirePermittedUserOrService()).thenReturn(actor);
    controller = new CalibrationScoreCorrectionController(service, authorization, courseAuthorization,
        new CalibrationVerificationIdempotency(registry, json));
  }

  @Test
  void firstAttemptCreatesOneDerivedRunAndStoresItForReplay() {
    UUID derivedRun = UUID.randomUUID();
    when(registry.replay(any(), any(), any(), any())).thenReturn(Optional.empty());
    when(service.correctReferenceScoresBatch(eq(courseId), eq(runId), any(), any()))
        .thenReturn(derived(derivedRun));

    ResponseEntity<CalibrationScoreCorrectionController.ScoreCorrectionRunResponse> response =
        controller.correctReferenceScoresBatch(courseId, runId, body(false, caseA, caseB), key);

    assertEquals(HttpStatus.CREATED, response.getStatusCode());
    assertEquals(derivedRun, response.getBody().runId());
    verify(service).correctReferenceScoresBatch(eq(courseId), eq(runId), any(),
        eq(new CalibrationScoreCorrectionService.Submission(false, key, actor)));
    verify(registry).complete(eq("CALIBRATION_CORRECT_REFERENCE_SCORES"), eq(actor), eq(key),
        eq(derivedRun), any());
  }

  @Test
  void sameKeyAndSameBodyReplaysStoredAnswerWithoutCreatingAnotherRun() {
    UUID derivedRun = UUID.randomUUID();
    var stored = CalibrationScoreCorrectionController.ScoreCorrectionRunResponse.from(derived(derivedRun));
    when(registry.replay(any(), any(), any(), any())).thenReturn(Optional.of(json.valueToTree(stored)));

    var response = controller.correctReferenceScoresBatch(courseId, runId, body(false, caseA, caseB), key);

    assertEquals(HttpStatus.CREATED, response.getStatusCode());
    assertEquals(derivedRun, response.getBody().runId());
    verifyNoInteractions(service);
  }

  @Test
  void sameKeyWithDifferentBodyIsRejectedAsUnprocessable() {
    when(registry.replay(any(), any(), any(), any())).thenThrow(new CodedException(
        CatalogCodes.LLM_IDEMPOTENCY_KEY_REUSED, "La Idempotency-Key fue usada con otro payload")
        .withHttpStatus(422));

    var failure = assertThrows(CodedException.class,
        () -> controller.correctReferenceScoresBatch(courseId, runId,
            body(false, caseA, caseB), key));

    assertEquals(CatalogCodes.LLM_IDEMPOTENCY_KEY_REUSED, failure.code());
    verifyNoInteractions(service);
  }

  @Test
  void orderOfCasesDoesNotChangeTheRequestHashButConfirmDoes() {
    when(registry.replay(any(), any(), any(), any())).thenReturn(Optional.empty());
    when(service.correctReferenceScoresBatch(any(), any(), any(), any())).thenReturn(derived(UUID.randomUUID()));

    var forward = body(false, caseA, caseB);
    var reversed = new BatchReferenceScoresRequest(
        List.of(forward.cases().get(1), forward.cases().get(0)), false);
    var confirmed = new BatchReferenceScoresRequest(forward.cases(), true);
    controller.correctReferenceScoresBatch(courseId, runId, forward, key);
    controller.correctReferenceScoresBatch(courseId, runId, reversed, key);
    controller.correctReferenceScoresBatch(courseId, runId, confirmed, key);

    ArgumentCaptor<String> hashes = ArgumentCaptor.forClass(String.class);
    verify(registry, org.mockito.Mockito.times(3)).replay(eq("CALIBRATION_CORRECT_REFERENCE_SCORES"),
        eq(actor), eq(key), hashes.capture());
    List<String> captured = hashes.getAllValues();
    assertEquals(captured.get(0), captured.get(1));
    assertNotEquals(captured.get(0), captured.get(2));
  }

  @Test
  void businessFailureReleasesTheKeySoTheSameIntentCanRetry() {
    when(registry.replay(any(), any(), any(), any())).thenReturn(Optional.empty());
    when(service.correctReferenceScoresBatch(any(), any(), any(), any()))
        .thenThrow(new CalibrationScoreCorrectionService.ConfirmationRequiredException(List.of()));

    assertThrows(CalibrationScoreCorrectionService.ConfirmationRequiredException.class,
        () -> controller.correctReferenceScoresBatch(courseId, runId, body(false, caseA, caseB), key));

    verify(registry).release("CALIBRATION_CORRECT_REFERENCE_SCORES", actor, key);
    verify(registry, never()).complete(any(), any(), any(), any(), any());
  }

  @Test
  void confirmationProblemCarriesStableCodeAndDifferences() {
    var problem = controller.confirmationRequired(
        new CalibrationScoreCorrectionService.ConfirmationRequiredException(List.of(
            new CalibrationScoreCorrectionService.ScoreDifference(1, "A", 50, 90, 40))));

    assertEquals(HttpStatus.CONFLICT, problem.getStatusCode());
    assertEquals("CALIBRATION_CONFIRMATION_REQUIRED", problem.getBody().getProperties().get("code"));
    assertEquals("confirmation_required", problem.getBody().getProperties().get("error"));
    assertEquals(1, ((List<?>) problem.getBody().getProperties().get("differences")).size());
  }

  private static Derived derived(UUID runId) {
    return new Derived(runId, UUID.randomUUID(), "QUEUED", UUID.randomUUID(), 0, false);
  }

  private BatchReferenceScoresRequest body(boolean confirm, UUID first, UUID second) {
    return new BatchReferenceScoresRequest(List.of(
        new BatchCase(first, Map.of("A", 50, "B", 60)),
        new BatchCase(second, Map.of("A", 70, "B", 80))), confirm);
  }
}
