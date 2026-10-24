package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TextChunkerRepositoryMetadataTest {

  private final TextChunker chunker = new TextChunker(1000, 200, 100);

  @Test
  void everyChunkKeepsTheRepositoryPathAndRevision() {
    ExtractedPage page = ExtractedPage.deRepositorio(
        1,
        "Arquitectura hexagonal\n\nTexto suficiente para superar el mínimo de cien caracteres "
            + "y quedar indexado sin problemas en el pipeline de prueba.",
        "docs/02-arquitectura/01-capas.md",
        "9c1f2ab7e4d3");

    List<DocumentChunk> chunks =
        chunker.createChunks(UUID.randomUUID(), UUID.randomUUID(), "apuntes", List.of(page));

    assertThat(chunks).isNotEmpty().allSatisfy(chunk -> {
      assertThat(chunk.sourcePath()).isEqualTo("docs/02-arquitectura/01-capas.md");
      assertThat(chunk.sourceRevision()).isEqualTo("9c1f2ab7e4d3");
    });
  }

  @Test
  void legacyChunksKeepNullMetadata() {
    ExtractedPage page = new ExtractedPage(
        1,
        "Texto suficiente para superar el mínimo de cien caracteres y quedar indexado en el "
            + "pipeline de prueba sin metadata de repositorio.");

    List<DocumentChunk> chunks =
        chunker.createChunks(UUID.randomUUID(), UUID.randomUUID(), "doc.pdf", List.of(page));

    assertThat(chunks).isNotEmpty().allSatisfy(chunk -> {
      assertThat(chunk.sourcePath()).isNull();
      assertThat(chunk.sourceRevision()).isNull();
    });
  }
}
