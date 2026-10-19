package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.service.ProviderCredentialAdminService.ConnectionResult;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ConnectionTestResultsTest {
  /** Reloj que el test adelanta a mano. */
  private static final class MovableClock extends Clock {
    private Instant now = Instant.parse("2026-10-19T12:00:00Z");

    void advance(Duration duration) {
      now = now.plus(duration);
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return now;
    }
  }

  private final MovableClock clock = new MovableClock();

  private final AtomicInteger calls = new AtomicInteger();

  private ConnectionResult probe() {
    return new ConnectionResult(calls.incrementAndGet(), List.of());
  }

  @Test
  void aSavedCredentialCallsTheProviderOncePerMinute() {
    var results = new ConnectionTestResults(List.of(), clock);
    UUID groq = UUID.randomUUID();
    UUID gemini = UUID.randomUUID();

    for (int i = 0; i < 20; i++) {
      assertThat(results.cached(groq, this::probe).latencyMs()).isEqualTo(1);
    }
    results.cached(gemini, this::probe);
    assertThat(calls).hasValue(2);

    clock.advance(Duration.ofSeconds(59));
    results.cached(groq, this::probe);
    assertThat(calls).hasValue(2);

    clock.advance(Duration.ofSeconds(1));
    assertThat(results.cached(groq, this::probe).latencyMs()).isEqualTo(3);
  }

  @Test
  void invalidatingForcesANewProbe() {
    var results = new ConnectionTestResults(List.of(), clock);
    UUID id = UUID.randomUUID();
    results.cached(id, this::probe);

    results.invalidate(id);

    assertThat(results.cached(id, this::probe).latencyMs()).isEqualTo(2);
  }

  @Test
  void withoutAnAllowlistEveryModelIsOffered() {
    var results = new ConnectionTestResults(List.of("", " "), clock);

    assertThat(results.allowed("anything/goes")).isTrue();
    assertThat(results.allowed(null)).isTrue();
  }

  @Test
  void theAllowlistIgnoresCaseTheModelsPrefixAndTheFreeSuffix() {
    var results = new ConnectionTestResults(
        List.of("openai/gpt-oss-120b", " Gemini-2.5-Flash ", "meta-llama/llama-3.3-70b-instruct:free"), clock);

    assertThat(results.allowed("OpenAI/GPT-OSS-120B")).isTrue();
    assertThat(results.allowed("openai/gpt-oss-120b:free")).isTrue();
    assertThat(results.allowed("models/gemini-2.5-flash")).isTrue();
    assertThat(results.allowed("meta-llama/llama-3.3-70b-instruct")).isTrue();
    assertThat(results.allowed("models/gemini-2.5-pro")).isFalse();
    assertThat(results.allowed("openai/gpt-4o")).isFalse();
    assertThat(results.allowed(null)).isFalse();
  }
}
