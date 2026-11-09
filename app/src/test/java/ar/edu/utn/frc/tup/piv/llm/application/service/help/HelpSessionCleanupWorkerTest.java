package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpChatSessionRepositoryPort;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class HelpSessionCleanupWorkerTest {

  @Test
  void purgeExpiredSessionsCallsRepositoryAndReturnsCount() {
    HelpChatSessionRepositoryPort repository = mock(HelpChatSessionRepositoryPort.class);
    when(repository.deleteExpired(any(Instant.class))).thenReturn(5);

    var worker = new HelpSessionCleanupWorker(repository);
    int result = worker.purgeExpiredSessions();

    assertThat(result).isEqualTo(5);
    verify(repository).deleteExpired(any(Instant.class));
  }
}
