package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialStagingPort;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LocalMaterialStagingAdapterTest {

  private static final Instant NOW = Instant.parse("2026-10-15T12:00:00Z");

  @TempDir Path directory;

  private LocalMaterialStagingAdapter adapter(boolean enabled) {
    return new LocalMaterialStagingAdapter(
        enabled, directory.toString(), 24, 1, Clock.fixed(NOW, ZoneOffset.UTC));
  }

  @Test
  void aStagedCopyIsReadBackAndDeleted() {
    LocalMaterialStagingAdapter staging = adapter(true);
    String key = MaterialStagingPort.key("6f1c2d4e-0000-4000-8000-000000000001", 3);

    staging.put(key, new byte[] {7, 8, 9});

    assertThat(staging.get(key)).hasValueSatisfying(bytes -> assertThat(bytes).containsExactly(7, 8, 9));
    staging.delete(key);
    assertThat(staging.get(key)).isEmpty();
  }

  @Test
  void aKeyWithPathSeparatorsIsNeverWrittenOrRead() {
    LocalMaterialStagingAdapter staging = adapter(true);

    staging.put("../fuera", new byte[] {1});
    staging.put(null, new byte[] {1});

    assertThat(directory.getParent().resolve("fuera.bin")).doesNotExist();
    assertThat(staging.get("../fuera")).isEmpty();
    assertThat(staging.get(null)).isEmpty();
    staging.delete("../fuera");
  }

  @Test
  void aDisabledStagingStoresNothing() {
    LocalMaterialStagingAdapter staging = adapter(false);

    staging.put("m-v1", new byte[] {1});

    assertThat(staging.get("m-v1")).isEmpty();
    staging.delete("m-v1");
    assertThat(directory).isEmptyDirectory();
  }

  @Test
  void nullBytesAreIgnored() {
    LocalMaterialStagingAdapter staging = adapter(true);

    staging.put("m-v1", null);

    assertThat(staging.get("m-v1")).isEmpty();
  }

  @Test
  void orphanCopiesOlderThanTheMaximumAgeArePurged() throws IOException {
    LocalMaterialStagingAdapter staging = adapter(true);
    Path orphan = Files.write(directory.resolve("viejo-v1.bin"), new byte[] {1});
    Files.setLastModifiedTime(orphan, FileTime.from(NOW.minus(Duration.ofHours(30))));
    Path recent = Files.write(directory.resolve("reciente-v1.bin"), new byte[] {1});
    Files.setLastModifiedTime(recent, FileTime.from(NOW.minus(Duration.ofHours(1))));

    staging.put("nuevo-v1", new byte[] {2});

    assertThat(orphan).doesNotExist();
    assertThat(recent).exists();
    assertThat(staging.get("nuevo-v1")).isPresent();
  }

  @Test
  void anUnwritableDirectoryDegradesWithoutThrowing() throws IOException {
    Path file = Files.write(directory.resolve("no-es-directorio"), new byte[] {1});
    LocalMaterialStagingAdapter staging =
        new LocalMaterialStagingAdapter(true, file.toString(), 24, 1, Clock.systemUTC());

    staging.put("m-v1", new byte[] {1});

    assertThat(staging.get("m-v1")).isEmpty();
    staging.purgeExpired();
  }

  @Test
  void aCopyThatWouldExceedTheTotalCapIsNotStaged() {
    LocalMaterialStagingAdapter staging = adapter(true);
    byte[] large = new byte[700 * 1024];

    staging.put("a-v1", large);
    staging.put("b-v1", large);

    assertThat(staging.get("a-v1")).isPresent();
    assertThat(staging.get("b-v1")).isEmpty();
    staging.delete("a-v1");
    staging.put("b-v1", large);
    assertThat(staging.get("b-v1")).isPresent();
  }

  @Test
  void twoSimultaneousCopiesCannotTogetherExceedTheCap() throws Exception {
    LocalMaterialStagingAdapter staging = adapter(true);
    byte[] large = new byte[700 * 1024];
    CountDownLatch start = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      for (String key : new String[] {"a-v1", "b-v1"}) {
        pool.submit(() -> {
          start.await();
          staging.put(key, large);
          return null;
        });
      }
      start.countDown();
      pool.shutdown();
      assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
    } finally {
      pool.shutdownNow();
    }

    assertThat(staging.stagedBytes()).isLessThanOrEqualTo(1024L * 1024L);
  }

  @Test
  void theStagingOnlyAcceptsCopiesThatFitUnderTheCap() {
    LocalMaterialStagingAdapter staging = adapter(true);

    assertThat(staging.accepts(700 * 1024)).isTrue();
    staging.put("a-v1", new byte[700 * 1024]);
    assertThat(staging.accepts(700 * 1024)).isFalse();
    assertThat(staging.accepts(100 * 1024)).isTrue();
    assertThat(adapter(false).accepts(1)).isFalse();
  }

  @Test
  void aStagingThatCannotBeMeasuredAcceptsNothing() throws IOException {
    Path file = Files.write(directory.resolve("no-es-directorio"), new byte[] {1});

    assertThat(new LocalMaterialStagingAdapter(true, file.toString(), 24, 1, Clock.systemUTC())
        .accepts(1)).isFalse();
  }

  @Test
  void theDisabledPortNeverStoresAnything() {
    MaterialStagingPort disabled = MaterialStagingPort.disabled();

    disabled.put("m-v1", new byte[] {1});
    disabled.delete("m-v1");

    assertThat(disabled.get("m-v1")).isEmpty();
    assertThat(disabled.accepts(1)).isFalse();
  }
}
