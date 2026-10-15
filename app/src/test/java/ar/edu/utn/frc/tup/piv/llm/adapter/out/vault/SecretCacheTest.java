package ar.edu.utn.frc.tup.piv.llm.adapter.out.vault;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.VaultSecret;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** ADR-027 §4.4: la key leída del Vault vive en memoria hasta 5 minutos. */
class SecretCacheTest {
  private static final VaultSecret V1 = new VaultSecret("tpi/g03/llm-providers/global/a", 1);
  private static final VaultSecret V2 = new VaultSecret("tpi/g03/llm-providers/global/a", 2);

  private final MutableClock clock = new MutableClock();

  @Test
  void keepsTheSecretUntilTheTtlAndThenForgetsIt() {
    var cache = new SecretCache(Duration.ofMinutes(1), clock);
    cache.put(V1, Map.of("apiKey", "k"));

    clock.advance(Duration.ofSeconds(59));
    assertThat(cache.get(V1)).contains(Map.of("apiKey", "k"));

    clock.advance(Duration.ofSeconds(1));
    assertThat(cache.get(V1)).isEmpty();
  }

  @Test
  void neverKeepsASecretForMoreThanFiveMinutes() {
    var cache = new SecretCache(Duration.ofHours(2), clock);
    cache.put(V1, Map.of("apiKey", "k"));

    clock.advance(Duration.ofMinutes(5));

    assertThat(cache.get(V1)).isEmpty();
  }

  @Test
  void eachVersionIsItsOwnEntryAndEvictingThePathDropsThemAll() {
    var cache = new SecretCache(Duration.ofMinutes(5), clock);
    cache.put(V1, Map.of("apiKey", "vieja"));
    cache.put(V2, Map.of("apiKey", "nueva"));

    assertThat(cache.get(V2)).contains(Map.of("apiKey", "nueva"));

    cache.evict(V1.path());

    assertThat(cache.get(V1)).isEmpty();
    assertThat(cache.get(V2)).isEmpty();
  }

  /** Reloj que avanza solo cuando el test lo pide. */
  private static final class MutableClock extends Clock {
    private Instant now = Instant.parse("2026-10-14T12:00:00Z");

    void advance(Duration step) {
      now = now.plus(step);
    }

    @Override
    public ZoneOffset getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(java.time.ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return now;
    }
  }
}
