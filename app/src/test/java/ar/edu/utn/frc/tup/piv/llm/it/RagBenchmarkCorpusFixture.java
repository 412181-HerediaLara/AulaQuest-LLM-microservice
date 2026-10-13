package ar.edu.utn.frc.tup.piv.llm.it;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagBenchmarkRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagBenchmarkCase;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VectorStorePort;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Carga el corpus sintético de benchmarking de Lara ({@code rag-benchmark-corpus.json}, #4000) en una
 * cohorte nueva: documentos activos con sus fragmentos vectorizados por el proveedor de embeddings
 * asignado, y los casos de prueba apuntando a esos documentos.
 */
final class RagBenchmarkCorpusFixture {

  /** Corpus embebido en los recursos de test. */
  static final String CORPUS = "rag-benchmark-corpus.json";

  /**
   * @param cohort cohorte donde quedó cargado
   * @param status estado declarado del corpus (p. ej. borrador pendiente de cátedra)
   * @param documents cantidad de documentos indexados
   * @param chunks cantidad de fragmentos indexados
   * @param cases casos cargados
   */
  record Loaded(UUID cohort, String status, int documents, int chunks, List<RagBenchmarkCase> cases) {
    int answerCases() {
      return (int) cases.stream().filter(c -> !c.expectAbstention()).count();
    }

    int abstentionCases() {
      return cases.size() - answerCases();
    }
  }

  private RagBenchmarkCorpusFixture() { }

  static Loaded load(
      ObjectMapper json,
      RagDocumentRepository documents,
      VectorStorePort vectorStore,
      EmbeddingInvocationService embeddings,
      RagBenchmarkRepository benchmark)
      throws IOException {
    JsonNode corpus;
    try (InputStream in = RagBenchmarkCorpusFixture.class.getClassLoader().getResourceAsStream(CORPUS)) {
      if (in == null) {
        throw new IllegalStateException("No se encontró " + CORPUS);
      }
      corpus = json.readTree(in);
    }
    UUID cohort = UUID.randomUUID();
    Map<String, UUID> documentIds = new HashMap<>();
    int chunkCount = 0;
    for (JsonNode doc : corpus.path("documents")) {
      UUID documentId = UUID.randomUUID();
      String fileName = doc.path("fileName").asText();
      List<DocumentChunk> chunks = new ArrayList<>();
      List<String> texts = new ArrayList<>();
      for (JsonNode chunk : doc.path("chunks")) {
        String text = chunk.path("text").asText();
        texts.add(text);
        chunks.add(
            DocumentChunk.nuevo(
                cohort,
                documentId,
                fileName,
                chunk.path("pageNumber").asInt(),
                chunk.path("chunkIndex").asInt(),
                text));
      }
      documents.save(
          new RagDocument(
              new RagDocument.Identity(documentId, cohort, OffsetDateTime.now()),
              new RagDocument.Metadata(fileName, 100, chunks.size(), chunks.size(), "corpus"),
              new RagDocument.Lifecycle(true)),
          "pdf".getBytes(StandardCharsets.UTF_8));
      vectorStore.indexChunks(documentId, chunks, embeddings.embedBatch(texts, Duration.ofSeconds(60)));
      documentIds.put(doc.path("key").asText(), documentId);
      chunkCount += chunks.size();
    }
    List<RagBenchmarkCase> cases = new ArrayList<>();
    for (JsonNode item : corpus.path("cases")) {
      boolean abstention = item.path("expectAbstention").asBoolean();
      UUID expectedId =
          abstention ? null : documentIds.get(item.path("expectedDocumentKey").asText(null));
      JsonNode page = item.path("expectedPageNumber");
      cases.add(
          benchmark.saveCase(
              new RagBenchmarkCase(
                  UUID.randomUUID(),
                  cohort,
                  item.path("queryText").asText(),
                  expectedId,
                  abstention ? null : item.path("expectedDocumentName").asText(null),
                  page.isNumber() ? page.asInt() : null,
                  abstention,
                  true)));
    }
    return new Loaded(cohort, corpus.path("status").asText(), documentIds.size(), chunkCount, cases);
  }
}
