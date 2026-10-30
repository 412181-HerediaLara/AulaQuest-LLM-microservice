package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.DiagramDecodeResult;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.PageType;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TextChunker;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class DiagramChunkFactoryTest {

  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID DOCUMENT = UUID.randomUUID();

  @Test
  void replacingAnObsoleteFigureLeavesContiguousChunkIndices() {
    DiagramChunkFactory factory =
        new DiagramChunkFactory(new TextChunker(1000, 200, 10), new RagMetrics());
    DocumentChunk obsolete =
        DocumentChunk.nuevo(COURSE, DOCUMENT, "apunte.pdf", 1, 0, "figura vieja")
            .conClasificacion(PageType.DIAGRAM.name(), null);
    DocumentChunk survivor =
        DocumentChunk.nuevo(COURSE, DOCUMENT, "apunte.pdf", 1, 1, "otra figura")
            .conClasificacion(PageType.DIAGRAM.name(), null);
    List<DocumentChunk> chunks = new ArrayList<>(List.of(obsolete, survivor));
    var titles = new HashMap<UUID, String>();
    titles.put(obsolete.id(), "Flujo de inscripción");
    titles.put(survivor.id(), "Otra figura");

    DiagramDecodeResult longer =
        new DiagramDecodeResult(
            1,
            1,
            new DiagramDecodeResult.DiagramClassification("Flujo de inscripción", "FLOWCHART"),
            "Descripción mucho más larga que reemplaza a la anterior.",
            "graph TD\nA-->B",
            List.of("A", "B"));

    factory.append(
        new RagVisualIndexer.Source(COURSE, DOCUMENT, "apunte.pdf"),
        longer,
        null,
        titles,
        chunks);

    assertThat(chunks).hasSize(2);
    assertThat(chunks).extracting(DocumentChunk::chunkIndex).containsExactly(0, 1);
    assertThat(chunks).extracting(DocumentChunk::contentText)
        .allSatisfy(content -> assertThat(content).doesNotContain("figura vieja"));
  }
}
