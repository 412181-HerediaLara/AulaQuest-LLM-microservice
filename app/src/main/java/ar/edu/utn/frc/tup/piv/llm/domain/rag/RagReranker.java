package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Re-ranking contextual en dominio puro (SDD 09, D1-D4). Ordena los
 * fragmentos incorporando cobertura léxica directa de la consulta y preferencia
 * por prosa explicativa, sin alterar la similitud vectorial publicada. */
public final class RagReranker {

  /** Ponderación máxima otorgada a la cobertura de términos de la consulta. */
  private static final double LEXICAL_WEIGHT = 0.10;

  /** Bonificación estructural para fragmentos de prosa frente a tablas o figuras. */
  private static final double PROSE_BONUS = 0.02;

  private RagReranker() { }

  /** Reordena por similitud, cobertura léxica y estructura, sin reescribir el
   * score vectorial de cada fragmento (SDD 09, D1-D4).
   * @param candidates fragmentos recuperados
   * @param query consulta del alumno
   * @return fragmentos ordenados, con la similitud original intacta */
  public static List<DocumentChunk> rerank(List<DocumentChunk> candidates, String query) {
    if (candidates == null || candidates.isEmpty()) {
      return List.of();
    }
    Comparator<DocumentChunk> bySimilarity =
        Comparator.comparingDouble(DocumentChunk::similarityScore).reversed();
    List<String> queryWords = ExcerptBlocks.words(query);
    if (queryWords.isEmpty()) {
      return candidates.stream()
          .sorted(bySimilarity
              .thenComparingInt(SupportPolicy::pageTypeRank)
              .thenComparingInt(DocumentChunk::pageNumber)
              .thenComparingInt(DocumentChunk::chunkIndex))
          .toList();
    }
    Set<String> distinctQueryWords = new HashSet<>(queryWords);
    return candidates.stream()
        .sorted(Comparator.comparingDouble(
                (DocumentChunk chunk) -> rankScore(chunk, distinctQueryWords)).reversed()
            .thenComparingInt(SupportPolicy::pageTypeRank)
            .thenComparing(bySimilarity)
            .thenComparingInt(DocumentChunk::pageNumber)
            .thenComparingInt(DocumentChunk::chunkIndex))
        .toList();
  }

  /** Score de ranking de un fragmento para una consulta. No se publica ni se
   * persiste: sirve para ordenar y para que MMR priorice el mismo criterio con
   * el que se ordenó la evidencia (SDD 09, D4).
   * @param chunk fragmento a puntuar
   * @param query consulta del alumno, o {@code null}
   * @return similitud más cobertura léxica y bonificación de prosa */
  public static double relevanceScore(DocumentChunk chunk, String query) {
    List<String> queryWords = ExcerptBlocks.words(query);
    if (queryWords.isEmpty()) {
      return chunk.similarityScore();
    }
    return rankScore(chunk, new HashSet<>(queryWords));
  }

  private static double rankScore(DocumentChunk chunk, Set<String> queryWords) {
    double lexicalCoverage = computeCoverage(chunk.contentText(), queryWords);
    double bonus = isProse(chunk) ? PROSE_BONUS : 0.0;
    // Sin tope: recortar a 1.0 borraba el boost justo en los candidatos de
    // mayor similitud y el re-ranking dejaba de distinguirlos.
    return chunk.similarityScore() + (LEXICAL_WEIGHT * lexicalCoverage) + bonus;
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
    return SupportPolicy.pageTypeRank(chunk) == 0;
  }
}
