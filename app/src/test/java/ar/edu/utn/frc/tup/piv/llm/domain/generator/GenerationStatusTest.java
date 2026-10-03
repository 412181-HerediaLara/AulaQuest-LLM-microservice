package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class GenerationStatusTest {

  @Test
  void thereAreExactlyFourStatesAndOnlyReadyAndFailedAreFinal() {
    assertThat(GenerationStatus.values())
        .containsExactly(
            GenerationStatus.PENDING,
            GenerationStatus.GENERATING,
            GenerationStatus.READY,
            GenerationStatus.FAILED);
    assertThat(GenerationStatus.PENDING.isTerminal()).isFalse();
    assertThat(GenerationStatus.GENERATING.isTerminal()).isFalse();
    assertThat(GenerationStatus.READY.isTerminal()).isTrue();
    assertThat(GenerationStatus.FAILED.isTerminal()).isTrue();
  }
}
