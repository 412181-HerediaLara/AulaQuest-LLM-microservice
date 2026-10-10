package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.model.AiCallEntry;
import ar.edu.utn.frc.tup.piv.llm.application.model.AiDailyUsage;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiCallLogPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

class AiCallLogWriterTest {

  private final List<AiCallEntry> saved = new CopyOnWriteArrayList<>();

  private static AiCallEntry entry(String outcome) {
    return new AiCallEntry(
        Instant.now(),
        new AiCallEntry.Call(ModelFunction.TUTOR, "acme", "m1"),
        AiCallAttribution.NONE,
        null,
        new AiCallEntry.Measure(1, 1, BigDecimal.ONE, 1L, outcome, 1),
        AiCallEntry.Trace.NONE);
  }

  private static AiCallLogPort port(java.util.function.Consumer<AiCallEntry> onSave) {
    return new AiCallLogPort() {
      @Override
      public void save(AiCallEntry entry) {
        onSave.accept(entry);
      }

      @Override
      public List<AiDailyUsage> successfulUsageSince(Instant since) {
        return List.of();
      }
    };
  }

  @Test
  void synchronousWriterSavesInTheCallingThread() {
    var thread = new java.util.concurrent.atomic.AtomicReference<Thread>();
    AiCallLogWriter.synchronous(port(e -> thread.set(Thread.currentThread()))).write(entry("OK"));

    assertThat(thread.get()).isSameAs(Thread.currentThread());
  }

  @Test
  void synchronousWriterSwallowsPortFailures() {
    AiCallLogWriter.synchronous(
            port(
                e -> {
                  throw new DataAccessResourceFailureException("base caída");
                }))
        .write(entry("OK"));

    assertThat(saved).isEmpty();
  }

  @Test
  void asyncWriterSavesInItsOwnThreadWithoutBlockingTheCaller() throws Exception {
    var release = new CountDownLatch(1);
    var done = new CountDownLatch(1);
    var thread = new java.util.concurrent.atomic.AtomicReference<Thread>();
    var writer =
        new AiCallLogWriter(
            port(
                e -> {
                  thread.set(Thread.currentThread());
                  await(release);
                  saved.add(e);
                  done.countDown();
                }),
            true,
            10);

    writer.write(entry("OK"));

    assertThat(saved).isEmpty();
    release.countDown();
    assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
    assertThat(thread.get()).isNotSameAs(Thread.currentThread());
    assertThat(thread.get().getName()).isEqualTo("ai-call-log-writer");
    writer.close();
  }

  @Test
  void asyncWriterDiscardsRowsWhenTheQueueIsFullAndNeverThrows() throws Exception {
    var release = new CountDownLatch(1);
    var started = new CountDownLatch(1);
    var writer =
        new AiCallLogWriter(
            port(
                e -> {
                  started.countDown();
                  await(release);
                  saved.add(e);
                }),
            true,
            1);

    writer.write(entry("A"));
    assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
    writer.write(entry("B"));
    writer.write(entry("C"));
    writer.write(entry("D"));
    release.countDown();
    writer.close();

    assertThat(saved).extracting(e -> e.measure().outcome()).containsExactly("A", "B");
  }

  @Test
  void closeWaitsForQueuedRowsAndSynchronousCloseDoesNothing() {
    var writer = new AiCallLogWriter(port(saved::add), true, 10);
    writer.write(entry("OK"));

    writer.close();

    assertThat(saved).hasSize(1);
    AiCallLogWriter.synchronous(port(saved::add)).close();
  }

  private static void await(CountDownLatch latch) {
    try {
      latch.await(5, TimeUnit.SECONDS);
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
    }
  }
}
