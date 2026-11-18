package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunkPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.LexicalIndexPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.LexicalLanguage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialIndexPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIndexMode;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VectorStorePort;
import ar.edu.utn.frc.tup.piv.llm.infrastructure.rag.config.RagIndexProperties;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Fachada configurable de indexado (LLM-EP09-H10, T2/T3): escribe los
 * artefactos de recuperación según la modalidad y expone si se generan
 * embeddings, para no invocar al proveedor en modo léxico. Con la Opción B del
 * ADR-025 el {@code tsvector} es una columna generada: la fila ya materializa
 * el léxico; igual se delega en {@link LexicalIndexPort} para permitir un motor
 * externo (Lucene) sin tocar a los consumidores. */
@Service
public final class ConfigurableMaterialIndexer implements MaterialIndexPort {

  /** Etiqueta del motor vectorial en las métricas. */
  private static final String MOTOR_VECTOR = "vector";
  /** Etiqueta del motor léxico en las métricas. */
  private static final String MOTOR_LEXICAL = "lexical";
  /** Etiqueta de resultado exitoso. */
  private static final String STATUS_SUCCESS = "success";
  /** Etiqueta de resultado fallido. */
  private static final String STATUS_FAILURE = "failure";

  /** Almacén vectorial de los fragmentos. */
  private final VectorStorePort vectorStore;
  /** Índice léxico seleccionable por configuración. */
  private final LexicalIndexPort lexicalIndex;
  /** Modalidad de indexado configurada. */
  private final RagIndexProperties properties;
  /** Métricas de observabilidad del indexado. */
  private final RagMetrics metrics;

  /** @param vectorStoreParam almacén vectorial de los fragmentos
   * @param lexicalIndexParam índice léxico
   * @param propertiesParam modalidad y motor configurados
   * @param metricsParam métricas de observabilidad RAG */
  public ConfigurableMaterialIndexer(
      VectorStorePort vectorStoreParam,
      LexicalIndexPort lexicalIndexParam,
      RagIndexProperties propertiesParam,
      RagMetrics metricsParam) {
    this.vectorStore = vectorStoreParam;
    this.lexicalIndex = lexicalIndexParam;
    this.properties = propertiesParam;
    this.metrics = metricsParam;
  }

  /** @return {@code true} si la modalidad configurada genera embeddings */
  @Override
  public boolean vectorsEnabled() {
    return properties.resolvedMode().indexesVectors();
  }

  @Override
  public void indexChunks(
      UUID documentId, List<DocumentChunk> chunks, List<EmbeddingResult> embeddings) {
    indexChunks(documentId, chunks, embeddings, Set.of());
  }

  @Override
  public void indexChunks(
      UUID documentId,
      List<DocumentChunk> chunks,
      List<EmbeddingResult> embeddings,
      Set<UUID> instructionSuspectIds) {
    int count = chunks == null ? 0 : chunks.size();
    long start = System.nanoTime();
    try {
      // La fila del fragmento materializa ambos artefactos (Opción B): el
      // vector
      // si hay embedding y el tsvector siempre.
      vectorStore.indexChunks(documentId, chunks, embeddings, instructionSuspectIds);
    } catch (RuntimeException failure) {
      metrics.recordIndexArtifacts(MOTOR_VECTOR, count, STATUS_FAILURE);
      throw failure;
    }
    metrics.recordIndexArtifacts(MOTOR_VECTOR, count, STATUS_SUCCESS);
    metrics.recordIndexDuration(MOTOR_VECTOR, Duration.ofNanos(System.nanoTime() - start));
    if (properties.resolvedMode().indexesLexical()) {
      lexicalIndex.indexChunks(documentId, chunks);
      metrics.recordIndexArtifacts(MOTOR_LEXICAL, count, STATUS_SUCCESS);
    }
  }

  @Override
  public void addChunk(DocumentChunk chunk, EmbeddingResult embedding) {
    vectorStore.addChunk(chunk, embedding);
    if (properties.resolvedMode().indexesLexical() && chunk != null) {
      lexicalIndex.indexChunks(chunk.documentId(), List.of(chunk));
      // Registro 2026-11-17: el fragmento nuevo toma el idioma del documento.
      if (properties.lexicalByLanguage()) {
        lexicalIndex.alignLanguage(chunk.documentId());
      }
    }
    metrics.recordIndexArtifacts(MOTOR_VECTOR, 1, STATUS_SUCCESS);
  }

  // Registro 2026-11-17: solo con el interruptor y con índice léxico. También
  // se aplica el español, para que un documento pueda volver a él si Cursos
  // corrige el idioma; si ya está en ese idioma, no se toca ninguna fila.
  @Override
  public void setLexicalLanguage(UUID documentId, String isoLanguage) {
    LexicalLanguage language = LexicalLanguage.fromIso(isoLanguage);
    if (properties.lexicalByLanguage() && properties.resolvedMode().indexesLexical()) {
      lexicalIndex.setLanguage(documentId, language);
    }
  }

  @Override
  public void deleteChunks(UUID documentId) {
    vectorStore.deleteChunks(documentId);
    if (properties.resolvedMode().indexesLexical()) {
      lexicalIndex.deleteChunks(documentId);
    }
  }

  @Override
  public DocumentChunkPage getChunks(UUID documentId, int page, int size) {
    return vectorStore.getChunks(documentId, page, size);
  }

  @Override
  public List<DocumentChunk> getChunks(UUID documentId) {
    return vectorStore.getChunks(documentId);
  }

  /** @return la modalidad de indexado vigente (para diagnóstico) */
  public RagIndexMode mode() {
    return properties.resolvedMode();
  }
}
