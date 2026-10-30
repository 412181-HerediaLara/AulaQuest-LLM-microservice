package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.DiagramDecodeResult;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.PageType;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TextChunker;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VisualChunkDeduplicator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Construye los chunks de los diagramas decodificados y decide si repiten a
 * otro ya indexado (SDD 09, D3-D5). Colaborador de {@link RagVisualIndexer}. */
final class DiagramChunkFactory {

  /** Segmentación del texto visual. */
  private final TextChunker chunker;

  /** Métricas de observabilidad del RAG. */
  private final RagMetrics metrics;

  /** @param chunkerParam segmenta el texto de los diagramas
   * @param metricsParam métricas de observabilidad */
  DiagramChunkFactory(TextChunker chunkerParam, RagMetrics metricsParam) {
    this.chunker = chunkerParam;
    this.metrics = metricsParam;
  }

  /** @param result diagrama decodificado
   * @return el contenido textual del chunk, sin encabezado de fuente
   *     (SDD 09, D3) */
  String content(DiagramDecodeResult result) {
    return interpretation(result) + "\n\n" + structure(result);
  }

  /** @param source cohorte, documento y material
   * @param result diagrama decodificado
   * @param imageRef imagen guardada, o {@code null}
   * @param figureTitles títulos de figura por id
   * @param chunks lista destino */
  void append(
      RagVisualIndexer.Source source,
      DiagramDecodeResult result,
      String imageRef,
      Map<UUID, String> figureTitles,
      List<DocumentChunk> chunks) {
    UUID courseCohortId = source.courseCohortId();
    UUID documentId = source.documentId();
    String fileName = source.fileName();
    String interpretation = interpretation(result);
    String structure = structure(result);
    String combined = interpretation + "\n\n" + structure;
    String title = result.classification().tituloDetectado();
    var decision = VisualChunkDeduplicator.decide(chunks, figureTitles,
        new VisualChunkDeduplicator.Candidate(documentId, result.pageNumber(),
            PageType.DIAGRAM.name(), title, combined));
    if (!decision.removeIds().isEmpty()) {
      chunks.removeIf(chunk -> decision.removeIds().contains(chunk.id()));
      decision.removeIds().forEach(figureTitles::remove);
      reindex(chunks);
      metrics.recordVisualDuplicateDiscarded();
    }
    if (decision.outcome() == VisualChunkDeduplicator.Outcome.DROP) {
      metrics.recordVisualDuplicateDiscarded();
      return;
    }
    if (decision.nearDuplicate()) {
      metrics.recordVisualNearDuplicate();
    }
    int before = chunks.size();
    if (combined.length() <= chunker.chunkSize()) {
      chunks.add(
          DocumentChunk.nuevo(
                  courseCohortId, documentId, fileName, result.pageNumber(), chunks.size(), combined)
              .conClasificacion(PageType.DIAGRAM.name(), imageRef));
    } else {
      addPieces(source, result.pageNumber(), interpretation, imageRef, chunks);
      addPieces(source, result.pageNumber(), structure, imageRef, chunks);
    }
    for (int i = before; i < chunks.size(); i++) {
      if (title != null && !title.isBlank()) {
        figureTitles.put(chunks.get(i).id(), title);
      }
    }
  }

  /** Deja los índices contiguos después de retirar una copia obsoleta: si no,
   * el fragmento nuevo reutiliza el índice de un superviviente.
   * @param chunks fragmentos a reindexar en su orden actual */
  private static void reindex(List<DocumentChunk> chunks) {
    for (int i = 0; i < chunks.size(); i++) {
      DocumentChunk chunk = chunks.get(i);
      if (chunk.chunkIndex() != i) {
        chunks.set(i, chunk.conIndice(i));
      }
    }
  }

  private void addPieces(
      RagVisualIndexer.Source source,
      int pageNumber,
      String text,
      String imageRef,
      List<DocumentChunk> chunks) {
    List<DocumentChunk> pieces =
        chunker.createChunks(
            source.courseCohortId(),
            source.documentId(),
            source.fileName(),
            List.of(new ExtractedPage(pageNumber, text)),
            0);
    if (pieces.isEmpty()) {
      pieces = List.of(
          DocumentChunk.nuevo(
              source.courseCohortId(), source.documentId(), source.fileName(), pageNumber, 0, text));
    }
    for (DocumentChunk piece : pieces) {
      chunks.add(
          DocumentChunk.nuevo(
                  source.courseCohortId(),
                  source.documentId(),
                  source.fileName(),
                  pageNumber,
                  chunks.size(),
                  piece.contentText())
              .conClasificacion(PageType.DIAGRAM.name(), imageRef));
    }
  }

  private static String interpretation(DiagramDecodeResult result) {
    return String.format("Tipo: %s%n%nInterpretación:%n%s", result.classification().tipoDiagrama(),
        result.interpretacion() != null ? result.interpretacion() : "");
  }

  private static String structure(DiagramDecodeResult result) {
    return String.format("Estructura:%n```mermaid%n%s%n```",
        result.mermaidCode() != null ? result.mermaidCode() : "");
  }
}
