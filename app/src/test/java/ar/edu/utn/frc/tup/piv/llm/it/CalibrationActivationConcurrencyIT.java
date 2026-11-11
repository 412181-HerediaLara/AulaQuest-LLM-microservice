package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CalibrationActivationConflictException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationActivationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationWorkflowService;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.boot.test.mock.mockito.MockBean;

/** Reproduce the global activation race with two independent database transactions. */
class CalibrationActivationConcurrencyIT extends AbstractIntegrationIT {
  @Autowired private JdbcTemplate template;
  @Autowired private PlatformTransactionManager transactionManager;
  @Autowired private CalibrationWorkflowService.CalibrationWorkflowStore workflow;
  @MockBean private CalibrationActivationService activationService;
  @MockBean private GoldenSetAuthorization identity;
  @MockBean private CourseAuthorization coursesAuthorization;

  private final List<UUID> courses = new ArrayList<>();
  private final List<UUID> runs = new ArrayList<>();
  private UUID rubricFamily;
  private UUID rubric;
  private UUID goldenFamily;
  private UUID golden;
  private UUID adapter;
  private UUID deployment;

  @AfterEach
  void cleanupOwnRows() {
    for (UUID course : courses) {
      template.update("delete from llm.event_outbox where message_key=?", course.toString());
      template.update("delete from llm.active_calibrations where course_id=?", course);
    }
    for (UUID run : runs) {
      template.update("delete from llm.calibration_runs where id=?", run);
    }
    if (deployment != null) {
      template.update("delete from llm.model_deployments where id=?", deployment);
    }
    if (adapter != null) {
      template.update("delete from llm.model_adapters where id=?", adapter);
    }
    if (rubric != null) {
      template.update("delete from llm.rubric_version_v2 where id=?", rubric);
    }
    if (rubricFamily != null) {
      template.update("delete from llm.rubric_families where id=?", rubricFamily);
    }
    if (golden != null) {
      template.update("delete from llm.golden_set_versions where id=?", golden);
    }
    if (goldenFamily != null) {
      template.update("delete from llm.golden_set_families where id=?", goldenFamily);
    }
  }

  @Test
  void concurrentGlobalActivationsHaveOneWinnerAndOneConflict() throws Exception {
    Fixture fixture = new Fixture();
    CountDownLatch bothTransactionsReady = new CountDownLatch(2);
    ExecutorService executor = Executors.newFixedThreadPool(2);
    try {
      List<Future<Outcome>> attempts = List.of(
          executor.submit(() -> activate(fixture.firstRun(), bothTransactionsReady)),
          executor.submit(() -> activate(fixture.secondRun(), bothTransactionsReady)));

      List<Outcome> outcomes = new ArrayList<>();
      for (Future<Outcome> attempt : attempts) {
        outcomes.add(attempt.get());
      }

      assertThat(outcomes.stream().filter(Outcome::succeeded).count())
          .as("una sola activación global debe ganar")
          .isEqualTo(1);
      assertThat(outcomes.stream().filter(outcome -> outcome.error() != null).count())
          .as("la transacción perdedora debe traducirse a conflicto 409")
          .isEqualTo(1);
      assertThat(outcomes.stream().map(Outcome::error).filter(java.util.Objects::nonNull))
          .extracting(Exception::getMessage)
          .containsExactly("CALIBRATION_ACTIVATION_CONFLICT");
      assertThat(template.queryForObject(
          "select count(*) from llm.active_calibrations where course_id=?",
          Integer.class, fixture.course())).isEqualTo(1);
      assertThat(template.queryForObject(
          "select calibration_run_id from llm.active_calibrations where course_id=?",
          UUID.class, fixture.course())).isIn(fixture.firstRun(), fixture.secondRun());
    } finally {
      executor.shutdownNow();
      executor.awaitTermination(10, TimeUnit.SECONDS);
    }
  }

  @Test
  void reactivatingTheSameRunCreatesANewActivationIdentity() {
    Fixture fixture = new Fixture();
    CallerIdentity actor =
        new CallerIdentity("admin-service", TEACHER, "request", "trace");

    new TransactionTemplate(transactionManager)
        .executeWithoutResult(
            status -> workflow.activate(fixture.course(), fixture.firstRun(), actor));
    UUID firstActivation =
        template.queryForObject(
            "select activation_id from llm.active_calibrations where course_id=?",
            UUID.class,
            fixture.course());

    new TransactionTemplate(transactionManager)
        .executeWithoutResult(
            status -> workflow.activate(fixture.course(), fixture.firstRun(), actor));
    UUID secondActivation =
        template.queryForObject(
            "select activation_id from llm.active_calibrations where course_id=?",
            UUID.class,
            fixture.course());

    assertThat(secondActivation).isNotEqualTo(firstActivation);
    assertThat(
            template.queryForObject(
                "select count(*) from llm.event_outbox where message_key=?",
                Integer.class,
                fixture.course().toString()))
        .isEqualTo(2);
  }

  @Test
  void losingActivationIsExposedAsSafeHttp409Problem() throws Exception {
    UUID courseId = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    CallerIdentity actor = new CallerIdentity("admin-service", TEACHER, "request", "trace");
    when(identity.requirePermittedUserOrService()).thenReturn(actor);
    doThrow(new CalibrationActivationConflictException())
        .when(activationService)
        .activateAndMigrate(
            org.mockito.ArgumentMatchers.eq(courseId),
            org.mockito.ArgumentMatchers.eq(runId),
            org.mockito.ArgumentMatchers.eq(actor),
            org.mockito.ArgumentMatchers.anyString(),
            org.mockito.ArgumentMatchers.anySet());

    mvc.perform(
            asHumanTeacher(
                    post("/api/llm/courses/{courseId}/calibrations/{runId}/activate", courseId, runId),
                    courseId)
                .content("{\"preview_token\":\"token\",\"challenge_ids\":[]}"))
        .andExpect(status().isConflict())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
        .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("secret-run-id"))));
  }

  private Outcome activate(UUID run, CountDownLatch bothReady) {
    try {
      new TransactionTemplate(transactionManager)
          .executeWithoutResult(
              status -> {
                bothReady.countDown();
                awaitBothTransactions(bothReady);
                if (!workflow.isPassed(courses.getFirst(), run)) {
                  throw new IllegalStateException("fixture run must be passed");
                }
                workflow.activate(
                    courses.getFirst(),
                    run,
                    new CallerIdentity("admin-service", TEACHER, "request", "trace"));
              });
      return new Outcome(true, null);
    } catch (CalibrationActivationConflictException exception) {
      return new Outcome(false, exception);
    }
  }

  private static void awaitBothTransactions(CountDownLatch bothReady) {
    try {
      if (!bothReady.await(10, TimeUnit.SECONDS)) {
        throw new IllegalStateException("las dos transacciones no llegaron a la barrera");
      }
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("interrumpido esperando la barrera", exception);
    }
  }

  private record Outcome(boolean succeeded, Exception error) { }

  private final class Fixture {
    private final UUID course = UUID.randomUUID();
    private final UUID firstRun = UUID.randomUUID();
    private final UUID secondRun = UUID.randomUUID();

    private Fixture() {
      courses.add(course);
      runs.add(firstRun);
      runs.add(secondRun);
      rubricFamily = UUID.randomUUID();
      rubric = UUID.randomUUID();
      goldenFamily = UUID.randomUUID();
      golden = UUID.randomUUID();
      adapter = UUID.randomUUID();
      deployment = UUID.randomUUID();
      template.update(
          "insert into llm.rubric_families(id,scope,course_id,name,next_version,created_by_user_id, organization_id)"
              + " values (?,'COURSE',?,?,2,?, 'a0000000-0000-4000-8000-000000000001')", rubricFamily, course,
          "activation-rubric-" + rubricFamily, TEACHER);
      template.update(
          "insert into llm.rubric_version_v2(id,family_id,version_no,state,created_by_user_id,"
              + "published_at,name) values (?, ?, 1, 'DRAFT', ?, null, 'Activation rubric')",
          rubric, rubricFamily, TEACHER);
      template.update(
          "insert into llm.golden_set_families(id,scope,course_id,name,next_version,created_by_user_id, organization_id)"
              + " values (?,'COURSE',?,?,2,?, 'a0000000-0000-4000-8000-000000000001')", goldenFamily, course,
          "activation-golden-" + goldenFamily, TEACHER);
      template.update(
          "insert into llm.golden_set_versions(id,family_id,version_no,state,created_by_user_id,"
              + "published_at) values (?, ?, 1, 'DRAFT', ?, null)", golden, goldenFamily, TEACHER);
      template.update(
          "insert into llm.model_adapters(id,provider,created_by_user_id) values (?, ?, ?)",
          adapter, "activation-adapter-" + adapter, TEACHER);
      template.update(
          "insert into llm.model_deployments(id,adapter_id,model_id,model_version,provider_key)"
              + " values (?, ?, 'activation-model', 'v1', 'fake')", deployment, adapter);
      for (UUID run : runs) {
        template.update(
            "insert into llm.calibration_runs(id,course_id,rubric_version_id,golden_set_version_id,"
                + "model_deployment_id,reason,created_by_user_id,state,finished_at) values (?, ?,"
                + " ?, ?, ?, 'MANUAL', ?, 'PASSED', now())", run, course, rubric, golden,
            deployment, TEACHER);
      }
    }

    private UUID course() {
      return course;
    }

    private UUID firstRun() {
      return firstRun;
    }

    private UUID secondRun() {
      return secondRun;
    }
  }
}
