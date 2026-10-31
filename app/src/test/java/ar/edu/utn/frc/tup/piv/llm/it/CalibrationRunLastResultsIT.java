package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunHistoryPort.DeploymentResult;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Ejecuta la selección del último resultado por modelo contra PostgreSQL. */
class CalibrationRunLastResultsIT extends AbstractIntegrationIT {
  @Autowired
  private CalibrationRunRepository runs;

  @Test
  void returnsOnlyTheLatestFinishedResultPerDeploymentOfTheRequestedCourse() {
    UUID course = UUID.randomUUID();
    UUID otherCourse = UUID.randomUUID();
    UUID shared = deployment();
    UUID second = deployment();
    UUID unfinished = deployment();
    run(course, shared, "FAILED", 1);
    UUID passed = run(course, shared, "PASSED", 2);
    jdbc.update("update llm.calibration_runs set mae_final=3.25,max_individual_error=7 where id=?", passed);
    var first = runs.lastResultsByDeployment(course);
    assertThat(first).hasSize(1);
    assertThat(first.getFirst().state()).isEqualTo("PASSED");
    assertThat(first.getFirst().maeFinal()).isEqualByComparingTo("3.25");
    assertThat(first.getFirst().maxIndividualError()).isEqualTo(7);
    assertThat(first.getFirst().failureCode()).isNull();

    UUID failed = run(course, shared, "FAILED", 3);
    jdbc.update("update llm.calibration_runs set failure_code='PROVIDER_ERROR' where id=?", failed);
    run(otherCourse, shared, "PASSED", 4);
    run(course, shared, "QUEUED", 5);
    run(course, shared, "RUNNING", 6);
    run(course, shared, "CANCELLED", 7);
    run(course, second, "PASSED", 1);
    run(course, unfinished, "RUNNING", 8);

    Map<UUID, DeploymentResult> results = runs.lastResultsByDeployment(course).stream()
        .collect(Collectors.toMap(DeploymentResult::deploymentId, Function.identity()));

    assertThat(results).containsOnlyKeys(shared, second);
    assertThat(results.get(shared))
        .isEqualTo(new DeploymentResult(shared, "FAILED", null, null, "PROVIDER_ERROR"));
    assertThat(results.get(second)).isEqualTo(new DeploymentResult(second, "PASSED", null, null, null));
    assertThat(runs.lastResultsByDeployment(otherCourse))
        .containsExactly(new DeploymentResult(shared, "PASSED", null, null, null));
    assertThat(runs.lastResultsByDeployment(UUID.randomUUID())).isEmpty();
  }

  private UUID deployment() {
    UUID adapter = UUID.randomUUID();
    UUID deployment = UUID.randomUUID();
    jdbc.update("insert into llm.model_adapters (id,provider,created_by_user_id) values (?,?,?)",
        adapter, "last-results-" + adapter, TEACHER);
    jdbc.update("insert into llm.model_deployments (id,adapter_id,model_id,model_version,provider_key)"
        + " values (?,?,'last-results-model','v1','fake')", deployment, adapter);
    return deployment;
  }

  private UUID run(UUID course, UUID deployment, String state, int ordinal) {
    UUID run = CalibrationRunFixture.insert(jdbc, course, "PASSED", deployment, TEACHER);
    jdbc.update("update llm.calibration_runs set state=cast(? as llm.calibration_state),"
        + " created_at=timestamp '2026-01-01' + ? * interval '1 minute',"
        + " finished_at=case when ? in ('PASSED','FAILED','CANCELLED')"
        + " then timestamp '2026-01-01' + ? * interval '1 minute' else null end where id=?",
        state, ordinal, state, ordinal, run);
    return run;
  }
}
