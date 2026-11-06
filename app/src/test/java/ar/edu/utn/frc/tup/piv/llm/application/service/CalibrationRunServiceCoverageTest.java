package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunTarget;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunView;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationStabilityGroup;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuditRecordPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationReproducibilityPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunManagementPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EffectiveRubricConfigurationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GoldenSetReferencePort;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CalibrationRunServiceCoverageTest {
  private final CalibrationRunManagementPort runs = mock(CalibrationRunManagementPort.class);
  private final CalibrationReproducibilityPort artifacts =
      mock(CalibrationReproducibilityPort.class);
  private final AuditRecordPort audit = mock(AuditRecordPort.class);
  private final GoldenSetReferencePort goldenSets = mock(GoldenSetReferencePort.class);
  private final EffectiveRubricConfigurationPort rubrics =
      mock(EffectiveRubricConfigurationPort.class);
  private final CalibrationRunService service =
      new CalibrationRunService(runs, artifacts, audit, new ObjectMapper(), goldenSets, rubrics, null);

  @Test
  void returnsTheFirstRunWhenEnqueueingAStabilityGroup() {
    UUID course = UUID.randomUUID(), rubric = UUID.randomUUID(), golden = UUID.randomUUID();
    UUID deployment = UUID.randomUUID(), key = UUID.randomUUID();
    when(goldenSets.countCases(golden)).thenReturn(3);
    when(goldenSets.hasCompleteReferenceScores(eq(golden), any())).thenReturn(true);
    when(rubrics.effectiveDimensions(rubric)).thenReturn(List.of());
    var first = new CalibrationRunView(UUID.randomUUID(), "QUEUED", 0);
    var second = new CalibrationRunView(UUID.randomUUID(), "QUEUED", 0);
    when(runs.createStability(
            eq(course),
            eq(new CalibrationRunTarget(rubric, golden, deployment)),
            eq(key),
            any(UUID.class),
            any()))
        .thenReturn(List.of(first, second));
    CallerIdentity actor =
        new CallerIdentity("courses-service", UUID.randomUUID(), "req-1", "trace-1");

    var result =
        service.enqueue(
            new CalibrationRunService.EnqueueRequest(
                course, rubric, golden, deployment, key, actor));

    assertThat(result.id()).isEqualTo(first.id());
    verify(artifacts, times(2)).snapshot(any(), any(), eq(""));
    verify(audit)
        .record(
            eq("calibration.queued"),
            eq("calibration-run"),
            eq(first.id()),
            eq(actor),
            anyString());
  }

  @Test
  void blocksAModularCalibrationWhenAGoldenSetMissesADimensionReference() {
    UUID course = UUID.randomUUID(), rubric = UUID.randomUUID(), golden = UUID.randomUUID();
    UUID deployment = UUID.randomUUID(), key = UUID.randomUUID();
    when(goldenSets.countCases(golden)).thenReturn(3);
    when(rubrics.effectiveDimensions(rubric)).thenReturn(List.of(
        new RubricDraftService.DimensionCustomInput("argumentacion", "Argumentación", "Criterio",
            null, java.math.BigDecimal.valueOf(100))));
    when(goldenSets.hasCompleteReferenceScores(golden, List.of("argumentacion"))).thenReturn(false);
    var actor = new CallerIdentity("courses-service", UUID.randomUUID(), "req-1", "trace-1");

    assertThatThrownBy(() -> service.enqueue(new CalibrationRunService.EnqueueRequest(
        course, rubric, golden, deployment, key, actor)))
        .isInstanceOf(CalibrationRunService.IncompleteGoldenSetException.class)
        .hasMessageContaining("referencias humanas completas");
  }

  @Test
  void rejectsAGoldenSetWithFewerCasesThanTheMinimum() {
    UUID course = UUID.randomUUID(), rubric = UUID.randomUUID(), golden = UUID.randomUUID();
    UUID deployment = UUID.randomUUID(), key = UUID.randomUUID();
    when(goldenSets.countCases(golden)).thenReturn(2);
    var actor = new CallerIdentity("courses-service", UUID.randomUUID(), "req-1", "trace-1");

    assertThatThrownBy(() -> service.enqueue(new CalibrationRunService.EnqueueRequest(
        course, rubric, golden, deployment, key, actor)))
        .isInstanceOf(CodedException.class)
        .satisfies(error -> assertThat(((CodedException) error).code())
            .isEqualTo(CatalogCodes.LLM_CALIBRATION_GOLDEN_SET_TOO_SMALL));
  }

  @Test
  void findsARunWithinACourse() {
    UUID course = UUID.randomUUID(), runId = UUID.randomUUID();
    when(runs.find(course, runId))
        .thenReturn(Optional.of(new CalibrationRunView(runId, "PASSED", 100)));
    assertThat(service.get(course, runId).id()).isEqualTo(runId);
  }

  @Test
  void rejectsAnUnknownRun() {
    UUID course = UUID.randomUUID(), runId = UUID.randomUUID();
    when(runs.find(course, runId)).thenReturn(Optional.empty());
    assertThatThrownBy(() -> service.get(course, runId))
        .isInstanceOf(ResourceNotFoundException.class)
        .hasMessage("La calibración no existe en el curso");
  }

  @Test
  void listsRunsAndStabilityGroups() {
    UUID course = UUID.randomUUID(), runId = UUID.randomUUID(), groupId = UUID.randomUUID();
    when(runs.list(course))
        .thenReturn(List.of(new CalibrationRunView(runId, "RUNNING", 30)));
    when(runs.stabilityGroups(course))
        .thenReturn(
            List.of(
                new CalibrationStabilityGroup(
                    groupId, "RUNNING", null, java.time.Instant.now(), null, List.of())));
    assertThat(service.list(course)).hasSize(1);
    assertThat(service.stabilityGroups(course).get(0).id()).isEqualTo(groupId);
  }
}
