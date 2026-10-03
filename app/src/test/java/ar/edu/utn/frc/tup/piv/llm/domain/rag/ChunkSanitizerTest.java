package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ChunkSanitizerTest {
  private final ChunkSanitizer sanitizer = new ChunkSanitizer();

  @Test
  void testSanitizeNull() {
    assertThat(sanitizer.sanitize(null, 10)).isEmpty();
  }

  @Test
  void testSanitizeEmptyOrBlankChunks() {
    UUID c = UUID.randomUUID();
    UUID d = UUID.randomUUID();
    List<DocumentChunk> chunks = List.of(
        DocumentChunk.nuevo(c, d, "d", 1, 0, ""),
        DocumentChunk.nuevo(c, d, "d", 1, 1, "   "),
        DocumentChunk.nuevo(c, d, "d", 1, 2, "valido")
    );
    assertThat(sanitizer.sanitize(chunks, 3)).hasSize(1);
    assertThat(sanitizer.sanitize(chunks, 3).get(0).contentText()).isEqualTo("valido");
  }

  @Test
  void testSanitizeMinSize() {
    UUID c = UUID.randomUUID();
    UUID d = UUID.randomUUID();
    List<DocumentChunk> chunks = List.of(
        DocumentChunk.nuevo(c, d, "d", 1, 0, "muy corto"),
        DocumentChunk.nuevo(c, d, "d", 1, 1, "este si tiene el largo necesario para pasar")
    );
    assertThat(sanitizer.sanitize(chunks, 20)).hasSize(1);
  }
}
