package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Proves D-146 with two transactions competing for the partial unique index. */
class SubcalibrationUniquenessIT extends AbstractIntegrationIT {
  @Autowired private JdbcTemplate jdbc;
  @Autowired private DataSource dataSource;

  private UUID course;
  private UUID challenge;
  private UUID baseline;
  private UUID overlay;
  private UUID firstRun;
  private UUID secondRun;
  private UUID rubric;
  private UUID golden;
  private UUID rubricFamily;
  private UUID goldenFamily;
  private UUID adapter;
  private UUID deployment;

  @AfterEach
  void cleanupOwnRows() {
    if (challenge == null) return;
    jdbc.update("delete from llm.challenge_subcalibration_runs where challenge_id=?", challenge);
    jdbc.update("delete from llm.challenge_calibration_overlays where overlay_id=?", overlay);
    jdbc.update("delete from llm.calibration_course_baselines where baseline_id=?", baseline);
    jdbc.update("delete from llm.calibration_runs where id in (?,?)", firstRun, secondRun);
    jdbc.update("delete from llm.model_deployments where id=?", deployment);
    jdbc.update("delete from llm.model_adapters where id=?", adapter);
    jdbc.update("delete from llm.rubric_version_v2 where id=?", rubric);
    jdbc.update("delete from llm.rubric_families where id=?", rubricFamily);
    jdbc.update("delete from llm.golden_set_versions where id=?", golden);
    jdbc.update("delete from llm.golden_set_families where id=?", goldenFamily);
  }

  @Test
  void concurrentClaimsHaveOneWinnerAndNoLoserRow() throws Exception {
    seed();
    CountDownLatch ready = new CountDownLatch(2);
    var executor = Executors.newFixedThreadPool(2);
    try {
      List<Future<Boolean>> results = List.of(
          executor.submit(() -> claim(firstRun, ready)),
          executor.submit(() -> claim(secondRun, ready)));
      assertThat(results.stream().map(this::get).filter(Boolean::booleanValue).count()).isEqualTo(1);
      assertThat(jdbc.queryForObject(
          "select count(*) from llm.challenge_subcalibration_runs where challenge_id=?",
          Integer.class, challenge)).isEqualTo(1);
    } finally {
      executor.shutdownNow();
      executor.awaitTermination(10, TimeUnit.SECONDS);
    }
  }

  private Boolean get(Future<Boolean> result) {
    try {
      return result.get();
    } catch (Exception exception) {
      throw new IllegalStateException(exception);
    }
  }

  private boolean claim(UUID run, CountDownLatch ready) {
    try {
      new TransactionTemplate(new DataSourceTransactionManager(dataSource))
          .executeWithoutResult(status -> {
            ready.countDown();
            await(ready);
            jdbc.update(
                "insert into llm.challenge_subcalibration_runs(course_id,challenge_id,overlay_id,"
                    + "calibration_run_id,state,active_slot,created_by_user_id) values(?,?,?,?,'RUNNING',true,?)",
                course, challenge, overlay, run, TEACHER);
          });
      return true;
    } catch (DataAccessException exception) {
      return false;
    }
  }

  private static void await(CountDownLatch ready) {
    try {
      if (!ready.await(10, TimeUnit.SECONDS)) {
        throw new IllegalStateException("las dos transacciones no llegaron a la barrera");
      }
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("interrumpido esperando la barrera", exception);
    }
  }

  private void seed() {
    course = UUID.randomUUID();
    challenge = UUID.randomUUID();
    baseline = UUID.randomUUID();
    overlay = UUID.randomUUID();
    firstRun = UUID.randomUUID();
    secondRun = UUID.randomUUID();
    rubric = UUID.randomUUID();
    golden = UUID.randomUUID();
    rubricFamily = UUID.randomUUID();
    goldenFamily = UUID.randomUUID();
    adapter = UUID.randomUUID();
    deployment = UUID.randomUUID();
    jdbc.update("insert into llm.rubric_families(id,scope,course_id,name,next_version,created_by_user_id, organization_id) values(?,'COURSE',?,?,2,?, 'a0000000-0000-4000-8000-000000000001')",
        rubricFamily, course, "sub-rubric-" + rubricFamily, TEACHER);
    jdbc.update("insert into llm.rubric_version_v2(id,family_id,version_no,state,created_by_user_id,name) values(?,?,1,'DRAFT',?,'Sub rubric')",
        rubric, rubricFamily, TEACHER);
    jdbc.update("insert into llm.golden_set_families(id,scope,course_id,name,next_version,created_by_user_id, organization_id) values(?,'COURSE',?,?,2,?, 'a0000000-0000-4000-8000-000000000001')",
        goldenFamily, course, "sub-golden-" + goldenFamily, TEACHER);
    jdbc.update("insert into llm.golden_set_versions(id,family_id,version_no,state,created_by_user_id) values(?,?,1,'DRAFT',?)",
        golden, goldenFamily, TEACHER);
    jdbc.update("insert into llm.model_adapters(id,provider,created_by_user_id) values(?,?,?)",
        adapter, "sub-adapter-" + adapter, TEACHER);
    jdbc.update("insert into llm.model_deployments(id,adapter_id,model_id,model_version,provider_key) values(?,?,?, 'v1','fake')",
        deployment, adapter, "sub-model-" + deployment);
    for (UUID run : List.of(firstRun, secondRun)) {
      jdbc.update("insert into llm.calibration_runs(id,course_id,rubric_version_id,golden_set_version_id,model_deployment_id,reason,created_by_user_id,state,finished_at) values(?,?,?,?,?,'MANUAL',?,'PASSED',now())",
          run, course, rubric, golden, deployment, TEACHER);
    }
    jdbc.update("insert into llm.calibration_course_baselines(baseline_id,course_id,calibration_run_id,rubric_version_id,golden_set_version_id,snapshot,created_by_user_id) values(?,?,?,?,?,'{}',?)",
        baseline, course, firstRun, rubric, golden, TEACHER);
    jdbc.update("insert into llm.challenge_calibration_overlays(overlay_id,course_id,challenge_id,baseline_id,golden_set_version_id,created_by_user_id,updated_by_user_id) values(?,?,?,?,?,?,?)",
        overlay, course, challenge, baseline, golden, TEACHER, TEACHER);
  }
}
