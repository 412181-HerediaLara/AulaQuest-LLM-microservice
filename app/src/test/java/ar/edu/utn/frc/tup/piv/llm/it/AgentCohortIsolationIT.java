package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PgVectorStoreAdapter;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.RagQueryService;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * LLM-S18-H01 #4043 con Postgres + pgvector reales: el contexto del @agente sale solo de documentos
 * activos de la cohorte de la mención, aunque otra cohorte o un documento retirado tengan el mismo
 * texto (y por lo tanto el mismo vector).
 */
@Tag(RagRegressionIT.TAG)
@DisplayName("LLM-S18-H01 #4043 — Aislamiento por cohorte del contexto del agente (pgvector real)")
class AgentCohortIsolationIT extends AbstractIntegrationIT {

  private static final String TEXT = "Un puntero almacena la dirección de memoria de otra variable.";

  @Autowired RagQueryService ragQueryService;
  @Autowired EmbeddingInvocationService embeddings;
  @Autowired PgVectorStoreAdapter vectorStore;
  @Autowired RagDocumentRepository documents;

  private UUID indexDocument(UUID cohortId, String name, boolean active) {
    UUID documentId = UUID.randomUUID();
    documents.save(
        new RagDocument(
            new RagDocument.Identity(documentId, cohortId, OffsetDateTime.now()),
            new RagDocument.Metadata(name, 10, 1, 0, "preview"),
            new RagDocument.Lifecycle(active)),
        "pdf".getBytes());
    vectorStore.indexChunks(
        documentId,
        List.of(DocumentChunk.nuevo(cohortId, documentId, name, 1, 0, TEXT)),
        List.of(embeddings.embed(TEXT, Duration.ofSeconds(5))));
    return documentId;
  }

  @Test
  @DisplayName("Con el mismo texto en otra cohorte y en un documento retirado, solo vuelve el propio")
  void onlyActiveDocumentsOfTheMentionCohortParticipate() {
    UUID cohortA = UUID.randomUUID();
    UUID cohortB = UUID.randomUUID();
    UUID activeA = indexDocument(cohortA, "apunte-a.pdf", true);
    UUID retiredA = indexDocument(cohortA, "apunte-a-viejo.pdf", false);
    UUID activeB = indexDocument(cohortB, "apunte-b.pdf", true);

    List<DocumentChunk> fromA = ragQueryService.queryCohortContext(cohortA, TEXT, 10);
    List<DocumentChunk> fromB = ragQueryService.queryCohortContext(cohortB, TEXT, 10);

    assertThat(fromA).isNotEmpty().extracting(DocumentChunk::documentId).containsOnly(activeA);
    assertThat(fromB).isNotEmpty().extracting(DocumentChunk::documentId).containsOnly(activeB);
    assertThat(fromA).extracting(DocumentChunk::documentId).doesNotContain(retiredA, activeB);
  }

  @Test
  @DisplayName("Una cohorte sin material propio no recibe fragmentos de ninguna otra")
  void cohortWithoutMaterialGetsNothing() {
    indexDocument(UUID.randomUUID(), "apunte-ajeno.pdf", true);

    assertThat(ragQueryService.queryCohortContext(UUID.randomUUID(), TEXT, 10)).isEmpty();
  }
}
