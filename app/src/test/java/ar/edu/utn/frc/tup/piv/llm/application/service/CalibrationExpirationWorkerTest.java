package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.Test;

class CalibrationExpirationWorkerTest {
  @Test
  void evaluatesTimeLimitExpirationsOnEachTick() {
    var expirations = mock(CalibrationExpirationService.class);
    new CalibrationExpirationWorker(expirations).evaluateExpirations();
    verify(expirations).expireByTimeLimit();
  }
}
