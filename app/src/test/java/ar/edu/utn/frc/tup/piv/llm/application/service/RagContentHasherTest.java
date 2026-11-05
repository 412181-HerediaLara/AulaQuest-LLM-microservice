package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedPage;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

class RagContentHasherTest {

  @Test
  void hashesNonEmptyBytes() {
    byte[] bytes = "Hola Mundo".getBytes(StandardCharsets.UTF_8);
    String hash = RagContentHasher.hash(bytes, null);

    assertThat(hash).isNotNull().hasSize(64);
  }

  @Test
  void hashesPagesWhenBytesAreNullOrEmpty() {
    List<ExtractedPage> pages = List.of(new ExtractedPage(1, "Texto de página", null));
    String hashFromNullBytes = RagContentHasher.hash(null, pages);
    String hashFromEmptyBytes = RagContentHasher.hash(new byte[0], pages);

    assertThat(hashFromNullBytes).isNotNull().isEqualTo(hashFromEmptyBytes);
  }

  @Test
  void returnsNullWhenNoContentToHash() {
    assertThat(RagContentHasher.hash(null, null)).isNull();
    assertThat(RagContentHasher.hash(new byte[0], List.of())).isNull();
    assertThat(RagContentHasher.hash(new byte[0], List.of(new ExtractedPage(1, "", null)))).isNull();
  }
}
