package ar.edu.utn.frc.tup.piv.llm.application.worker;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagIngestionObservationPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMetrics;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagJobState;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.EventOutboxRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Verifica que el monitor separa la ausencia de resultado del retraso del relay. */
class RagIngestionObservationWorkerTest {

  @Test
  void observesTerminalResultsAndPendingOutboxSeparately() {
    RagIngestionObservationPort jobs = mock(RagIngestionObservationPort.class);
    EventOutboxRepository outbox = mock(EventOutboxRepository.class);
    RagMetrics metrics = mock(RagMetrics.class);
    Clock clock = Clock.fixed(Instant.parse("2026-10-12T12:00:00Z"), ZoneOffset.UTC);
    var missing = new RagIngestionJob(
        new RagIngestionJob.Identity(UUID.randomUUID(), UUID.randomUUID()),
        new RagIngestionJob.Source(
            "material-1", SourceType.LINK, "url", null, 4,
            new RagIngestionJob.Correlation("trace-1", "request-1")),
        new RagIngestionJob.Progress(
            RagJobState.FAILED, 0, null, null, null,
            OffsetDateTime.now(clock).minusMinutes(10)));
    when(jobs.observeMaterialResults(any(), any()))
        .thenReturn(new RagIngestionObservationPort.ResultObservation(7, 2, List.of(missing)));
    when(outbox.countUnpublishedMaterialResults(any())).thenReturn(3L);

    new RagIngestionObservationWorker(
            jobs,
            outbox,
            metrics,
            clock,
            new RagIngestionObservationWorker.Windows(
                Duration.ofHours(24), Duration.ofMinutes(5), Duration.ofMinutes(5)))
        .observe();

    verify(metrics).recordIngestionObservation(7, 2, 1, 3, true);
    verify(metrics).recordIngestionQueueState(any());
    verify(jobs).observeMaterialResults(eq(OffsetDateTime.now(clock).minusHours(24)),
        eq(OffsetDateTime.now(clock).minusMinutes(5)));
  }
}
