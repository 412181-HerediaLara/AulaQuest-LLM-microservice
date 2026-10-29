package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Re-ranking contextual en dominio puro (SDD 10, D13). Ajusta la relevancia
 * vectorial incorporando cobertura léxica directa de la consulta y preferencia
 * por prosa explicativa. */
public final class RagReranker {

  /** Ponderación máxima otorgada a la cobertura de términos de la consulta. */
  private static final double LEXICAL_WEIGHT = 0.10;

  /** Bonificación estructural para fragmentos de prosa frente a tablas o figuras. */
  private static final double PROSE_BONUS = 0.02;

  private RagReranker() { }

  /** Reordena los fragmentos candidatos ajustando su puntaje de similitud
   * según la presencia de los términos de la consulta y su estructura.
   * @param candidates lista de fragmentos recuperados
   * @param query texto de la consulta del alumno
   * @return fragmentos ordenados por puntaje re-rankeado descendente */
  public static List<DocumentChunk> rerank(List<DocumentChunk> candidates, String query) {
    if (candidates == null || candidates.isEmpty()) {
      return List.of();
    }
    List<String> queryWords = ExcerptBlocks.words(query);
    if (queryWords.isEmpty()) {
      return candidates.stream()
          .sorted(Comparator.comparingDouble(DocumentChunk::similarityScore).reversed())
          .toList();
    }
    Set<String> distinctQueryWords = new HashSet<>(queryWords);
    List<DocumentChunk> reranked = new ArrayList<>(candidates.size());
    for (DocumentChunk chunk : candidates) {
      double lexicalCoverage = computeCoverage(chunk.contentText(), distinctQueryWords);
      double bonus = isProse(chunk) ? PROSE_BONUS : 0.0;
      double newScore = Math.min(1.0, chunk.similarityScore() + (LEXICAL_WEIGHT * lexicalCoverage) + bonus);
      reranked.add(chunk.conSimilitud(newScore));
    }
    return reranked.stream()
        .sorted(Comparator.comparingDouble(DocumentChunk::similarityScore).reversed()
            .thenComparingInt(SupportPolicy::pageTypeRank))
        .toList();
  }

  private static double computeCoverage(String content, Set<String> queryWords) {
    if (content == null || content.isBlank() || queryWords.isEmpty()) {
      return 0.0;
    }
    Set<String> contentWords = new HashSet<>(ExcerptBlocks.words(content));
    long matches = queryWords.stream().filter(contentWords::contains).count();
    return (double) matches / queryWords.size();
  }

  private static boolean isProse(DocumentChunk chunk) {
    String pageType = chunk.pageType();
    if (pageType == null) {
      return true;
    }
    return switch (pageType.trim().toUpperCase(Locale.ROOT)) {
      case "TABLE", "FIGURE", "DIAGRAM" -> false;
      default -> true;
    };
  }
}
