package ar.edu.utn.frc.tup.piv.llm.it;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationExpirationAdapter;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationActivationEventPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationExpirationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CorrelationFactory;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.JdbcTemplate;

/** Verifica las razones de vencimiento de una corrida al cambiar su rúbrica o su Golden Set. */
@EnabledIfSystemProperty(named = "integration", matches = "true")
class CalibrationExpirationReasonsIT extends AbstractIntegrationIT {
  @Test
  void expiresFamilyChangesWithStableReasonAndDoesNotScheduleAnything() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    CalibrationRunRepository runs = mock(CalibrationRunRepository.class);
    UUID family = UUID.randomUUID();
    UUID rubricRun = UUID.randomUUID();
    UUID goldenRun = UUID.randomUUID();
    when(jdbc.queryForList(anyString(), eq(UUID.class), eq(family), eq(family)))
        .thenReturn(List.of(rubricRun), List.of(goldenRun));

    var events = mock(CalibrationActivationEventPort.class);
    var service = new CalibrationExpirationService(new CalibrationExpirationAdapter(jdbc, runs), events, new CorrelationFactory());
    service.expireByRubric(family);
    service.expireByGoldenSet(family);

    verify(runs).expire(rubricRun, "NEW_RUBRIC_VERSION");
    verify(runs).expire(goldenRun, "NEW_GOLDEN_SET_VERSION");
  }
}
