package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CourseBaseline;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

class CalibrationHierarchyRepositoryTest {
  @Test
  void createsTheSameSnapshotAndHashForTheSameBaseline() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    doReturn(1).when(jdbc).update(anyString(), any(Object[].class));
    CalibrationHierarchyRepository repository = new CalibrationHierarchyRepository(jdbc,
        new ObjectMapper());
    CourseBaseline baseline = baseline();
    UUID actor = UUID.randomUUID();
    CallerIdentity caller = new CallerIdentity("courses-service", actor, "req", "trace");

    CourseBaseline first = repository.saveBaseline(baseline, caller);
    CourseBaseline second = repository.saveBaseline(baseline, caller);

    ArgumentCaptor<Object[]> values = ArgumentCaptor.forClass(Object[].class);
    verify(jdbc, org.mockito.Mockito.times(2)).update(anyString(), values.capture());
    assertThat(values.getAllValues().get(0)[5]).isEqualTo(first.profileHash());
    assertThat(values.getAllValues().get(0)[6]).isEqualTo(values.getAllValues().get(1)[6]);
    assertThat(values.getAllValues().get(0)[6].toString())
        .contains(baseline.courseId().toString(), baseline.calibrationRunId().toString(),
            baseline.rubricVersionId().toString(), baseline.goldenSetVersionId().toString());
    assertThat(values.getAllValues().get(0)[7]).isEqualTo(actor);
    assertThat(values.getAllValues().get(1)[7]).isEqualTo(actor);
    assertThat(values.getAllValues().get(0)[7]).isNotEqualTo(baseline.id());
    assertThat(first.profileHash()).isEqualTo(second.profileHash());
  }

  @Test
  void changesTheHashWhenAComposedReferenceChanges() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    doReturn(1).when(jdbc).update(anyString(), any(Object[].class));
    CalibrationHierarchyRepository repository = new CalibrationHierarchyRepository(jdbc,
        new ObjectMapper());
    CourseBaseline original = baseline();
    CourseBaseline changed = new CourseBaseline(original.id(), original.courseId(),
        original.calibrationRunId(), UUID.randomUUID(), original.goldenSetVersionId(), "ignored");
    CallerIdentity caller =
        new CallerIdentity("courses-service", UUID.randomUUID(), "req", "trace");

    CourseBaseline savedOriginal = repository.saveBaseline(original, caller);
    CourseBaseline savedChanged = repository.saveBaseline(changed, caller);

    assertThat(savedChanged.profileHash()).isNotEqualTo(savedOriginal.profileHash());
  }

  private CourseBaseline baseline() {
    return new CourseBaseline(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
        UUID.randomUUID(), UUID.randomUUID(), "ignored");
  }
}
