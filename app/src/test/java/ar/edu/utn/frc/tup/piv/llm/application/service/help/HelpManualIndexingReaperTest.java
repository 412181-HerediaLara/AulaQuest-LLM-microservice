package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpManualRepositoryPort;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class HelpManualIndexingReaperTest {

  @Test
  void failsIndexingsOlderThanTheTimeoutAndReportsHowMany() {
    HelpManualRepositoryPort repository = mock(HelpManualRepositoryPort.class);
    when(repository.failStaleIndexing(any(Instant.class), anyString())).thenReturn(2);
    var reaper = new HelpManualIndexingReaper(repository, 15);

    Instant before = Instant.now();
    int failed = reaper.failAbandonedIndexing();

    ArgumentCaptor<Instant> cutoff = ArgumentCaptor.forClass(Instant.class);
    verify(repository).failStaleIndexing(cutoff.capture(), anyString());
    assertThat(failed).isEqualTo(2);
    assertThat(cutoff.getValue()).isBefore(before.minus(Duration.ofMinutes(14)));
  }

  @Test
  void doesNothingWhenNoIndexingIsStale() {
    HelpManualRepositoryPort repository = mock(HelpManualRepositoryPort.class);

    assertThat(new HelpManualIndexingReaper(repository, 15).failAbandonedIndexing()).isZero();
  }
}
