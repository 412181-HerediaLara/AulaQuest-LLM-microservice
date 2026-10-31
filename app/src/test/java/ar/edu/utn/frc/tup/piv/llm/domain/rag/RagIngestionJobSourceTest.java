package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class RagIngestionJobSourceTest {

  @Test
  void keepsTheRequestedRefAndAddsTheResolvedRevision() {
    RagIngestionJob.Source source = source("main");

    RagIngestionJob.Source resolved = source.conRevision(
        "9c1f2ab7e4d3c8b5a6f7e8d9c0b1a2f3e4d5c6b7");

    assertThat(resolved.sourceRef()).isEqualTo("main");
    assertThat(resolved.resolvedRevision())
        .isEqualTo("9c1f2ab7e4d3c8b5a6f7e8d9c0b1a2f3e4d5c6b7");
  }

  @Test
  void aNullRevisionDoesNotOverwriteTheRequestedRef() {
    RagIngestionJob.Source resolved = source("main").conRevision(null);

    assertThat(resolved.sourceRef()).isEqualTo("main");
    assertThat(resolved.resolvedRevision()).isNull();
  }

  private static RagIngestionJob.Source source(String ref) {
    return new RagIngestionJob.Source(
        "c1", SourceType.REPOSITORY, "https://github.com/utn-frc/apuntes", null, 1,
        new RagIngestionJob.Correlation("tp", "req"),
        null, null, null, "apuntes", null, null, null, null,
        ref, "docs/02-arquitectura", "CC-BY-4.0", null, null);
  }
}
