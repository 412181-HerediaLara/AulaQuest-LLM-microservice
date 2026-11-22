package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.IdempotencyKeyReusedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseCalibrationPermissionPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.AuthoringJobRunner;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.EvaluatorAuthoringService;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.EvaluatorAuthoringService.Submission;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringFixtures;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJob;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.PromptDraftInput;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.PromptDraftResult;
import ar.edu.utn.frc.tup.piv.llm.provider.fake.FakeProviderAdapter;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** Prompt detallado del evaluador con Postgres real: el pedido se encola por
 * {@link EvaluatorAuthoringService} (la ruta HTTP se retiró con la poda de la
 * decisión 19), el worker lo corre con el proveedor fake por el AI Gateway, el
 * resultado queda consultable y la entrada se borra al terminar. */
class EvaluationPromptDraftIT extends AbstractIntegrationIT {
  @Autowired private AuthoringJobRunner runner;
  @Autowired private EvaluatorAuthoringService authoring;
  @MockitoBean CourseCalibrationPermissionPort calibrationPermissions;

  @BeforeEach
  void authoringModel() {
    seedFakeFunctionAssignment("generator", FakeProviderAdapter.EVALUATOR_AUTHORING_MODEL_ID);
    lenient().when(calibrationPermissions.permissionOf(any())).thenReturn(CalibrationPermission.ALLOWED);
  }

  private static CallerIdentity teacher() {
    return new CallerIdentity("practice-service", TEACHER, "req-prompt-draft-it", "trace-prompt-draft-it");
  }

  private AuthoringJob submit(UUID course, PromptDraftInput input, UUID key) {
    return authoring.submit(new Submission(course, AuthoringJobKind.PROMPT_DRAFT, input, key), teacher());
  }

  private AuthoringJob find(UUID course, UUID id) {
    return authoring.find(course, AuthoringJobKind.PROMPT_DRAFT, id).orElseThrow();
  }

  private void runEverythingQueued() {
    while (runner.runNext()) {
      // Corre lo encolado por este y otros tests del mismo contexto.
    }
  }

  @Test
  void aTeacherGetsADetailedPromptOnceTheWorkerRuns() throws Exception {
    UUID course = UUID.randomUUID();
    var queued = submit(course, AuthoringFixtures.input(), null);
    assertThat(queued.status()).isEqualTo(AuthoringJobStatus.QUEUED);

    runEverythingQueued();

    var done = find(course, queued.id());
    assertThat(done.status()).isEqualTo(AuthoringJobStatus.COMPLETED);
    PromptDraftResult result = json.readValue(done.payload().result(), PromptDraftResult.class);
    assertThat(result.detailedPrompt()).isNotBlank();
    assertThat(result.warnings().get(0).type()).isEqualTo("ASSUMPTION");
    assertThat(result.generatorVersion()).isEqualTo("prompt-draft-v2");
    assertThat(jdbc.queryForObject("select input is null from llm.evaluator_authoring_jobs where id = ?",
        Boolean.class, queued.id())).isTrue();
    assertThat(authoring.find(UUID.randomUUID(), AuthoringJobKind.PROMPT_DRAFT, queued.id()))
        .as("otro curso no lo ve").isEmpty();
  }

  @Test
  void aCourseAwaitingAiCanAuthorADetailedPrompt() throws Exception {
    UUID course = UUID.randomUUID();
    when(modes.modeOf(course)).thenReturn(CourseAiMode.NO_AI);
    when(calibrationPermissions.permissionOf(course)).thenReturn(CalibrationPermission.ALLOWED);
    var queued = submit(course, AuthoringFixtures.input(), null);

    runEverythingQueued();

    var done = find(course, queued.id());
    assertThat(done.status()).isEqualTo(AuthoringJobStatus.COMPLETED);
    assertThat(json.readValue(done.payload().result(), PromptDraftResult.class).detailedPrompt()).isNotBlank();
  }

  @Test
  void theSameKeyReturnsTheSameRequestAndAnotherInputIsRejected() {
    UUID course = UUID.randomUUID();
    UUID key = UUID.randomUUID();
    var first = submit(course, AuthoringFixtures.input(), key);
    var again = submit(course, AuthoringFixtures.input(), key);

    assertThat(again.id()).isEqualTo(first.id());
    var other = new PromptDraftInput("Evaluá si el alumno piensa antes de pedir código.",
        List.of(AuthoringFixtures.dimension("autonomia", 60), AuthoringFixtures.dimension("claridad", 40)));
    assertThatThrownBy(() -> submit(course, other, key)).isInstanceOf(IdempotencyKeyReusedException.class);
  }

  @Test
  void aJobWhoseLeaseExpiredAfterItsLastAttemptFailsInsteadOfRunningAgain() {
    UUID course = UUID.randomUUID();
    var queued = submit(course, AuthoringFixtures.input(), null);
    jdbc.update("update llm.evaluator_authoring_jobs set status = 'RUNNING', attempts = 3,"
        + " lease_until = now() - interval '1 minute' where id = ?", queued.id());

    runEverythingQueued();

    var failed = find(course, queued.id());
    assertThat(failed.status()).isEqualTo(AuthoringJobStatus.FAILED);
    assertThat(failed.payload().failureCode()).isEqualTo(AuthoringJobRunner.AUTHORING_FAILED);
  }
}
