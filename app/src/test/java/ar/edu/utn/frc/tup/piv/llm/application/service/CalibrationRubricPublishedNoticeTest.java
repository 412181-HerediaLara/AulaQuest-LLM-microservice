package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationActivationEventPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationExpirationPort;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Publicar una rúbrica avisa si la calibración vigente la usa, y no expira nada. */
class CalibrationRubricPublishedNoticeTest {

  @Test
  void aPublishedRubricUsedByAnActiveRunAsksForRecalibrationWithoutExpiringIt() {
    var port = mock(CalibrationExpirationPort.class);
    UUID family = UUID.randomUUID();
    UUID activeRun = UUID.randomUUID();
    when(port.byRubricFamily(family)).thenReturn(List.of(activeRun));
    var service = new CalibrationExpirationService(port, mock(CalibrationActivationEventPort.class),
        new CorrelationFactory());

    var notice = service.rubricPublished(family);

    assertThat(notice.required()).isTrue();
    assertThat(notice.message()).isEqualTo(CalibrationExpirationService.RECALIBRATION_MESSAGE);
    verify(port, never()).expire(any(), anyString());
  }

  @Test
  void aPublishedRubricWithoutActiveRunsDoesNotAskForAnything() {
    var port = mock(CalibrationExpirationPort.class);
    UUID family = UUID.randomUUID();
    when(port.byRubricFamily(family)).thenReturn(List.of());
    var service = new CalibrationExpirationService(port, mock(CalibrationActivationEventPort.class),
        new CorrelationFactory());

    var notice = service.rubricPublished(family);

    assertThat(notice.required()).isFalse();
    assertThat(notice.message()).isNull();
    verify(port, never()).expire(any(), anyString());
  }
}
