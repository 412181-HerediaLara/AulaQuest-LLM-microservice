package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RagCitationFactoryTest {

  @Test
  void includesTheRepositoryPathAndRevisionWhenPresent() {
    DocumentChunk chunk = DocumentChunk.nuevo(
            UUID.randomUUID(), UUID.randomUUID(), "apuntes", 1, 0,
            "La arquitectura hexagonal separa dominio e infraestructura.")
        .conSeccion("Arquitectura > Capas")
        .conFuente("docs/02-arquitectura/01-capas.md", "abc123")
        .conSimilitud(0.87);

    List<RagChatService.SourceCitation> citations =
        RagCitationFactory.build(List.of(chunk), 100);

    assertThat(citations).hasSize(1);
    assertThat(citations.get(0).sourcePath()).isEqualTo("docs/02-arquitectura/01-capas.md");
    assertThat(citations.get(0).sourceRevision()).isEqualTo("abc123");
  }

  @Test
  void keepsLegacyCitationsWithoutRepositoryMetadata() {
    DocumentChunk chunk = DocumentChunk.nuevo(
        UUID.randomUUID(), UUID.randomUUID(), "doc.pdf", 1, 0, "Texto de un PDF.");

    List<RagChatService.SourceCitation> citations =
        RagCitationFactory.build(List.of(chunk), 100);

    assertThat(citations.get(0).sourcePath()).isNull();
    assertThat(citations.get(0).sourceRevision()).isNull();
  }
}
