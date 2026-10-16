package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

class RagEmbeddingPolicyTest {

  @Test
  void generatesEmbeddingsWhenEnabled() {
    AtomicBoolean called = new AtomicBoolean(false);

    List<EmbeddingResult> result =
        RagEmbeddingPolicy.whenEnabled(
            true,
            () -> {
              called.set(true);
              return List.of(new EmbeddingResult(new float[768], "fake", "fake-768"));
            });

    assertThat(called).isTrue();
    assertThat(result).hasSize(1);
  }

  @Test
  void skipsTheProviderWhenDisabled() {
    AtomicBoolean called = new AtomicBoolean(false);

    List<EmbeddingResult> result =
        RagEmbeddingPolicy.whenEnabled(
            false,
            () -> {
              called.set(true);
              return List.of();
            });

    assertThat(called).isFalse();
    assertThat(result).isNull();
  }
}
