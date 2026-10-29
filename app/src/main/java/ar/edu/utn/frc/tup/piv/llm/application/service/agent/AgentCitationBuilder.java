package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExcerptExtractor;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Arma las citas de una mención: una por página y con extracto de prosa
 * (SDD 09, D1-D3/D7). */
final class AgentCitationBuilder {

  private AgentCitationBuilder() { }

  /** @param chunks evidencia, de mayor a menor similitud
   * @param query pregunta de la mención, para puntuar la prosa
   * @param metrics métricas de citas
   * @return las citas, sin páginas repetidas */
  static List<AgentMentionService.Citation> build(
      List<DocumentChunk> chunks, String query, AgentMentionMetrics metrics) {
    Map<String, DocumentChunk> byPage = new LinkedHashMap<>();
    for (DocumentChunk chunk : chunks) {
      byPage.merge(chunk.documentId() + "#" + chunk.pageNumber(), chunk,
          (current, candidate) ->
              candidate.similarityScore() > current.similarityScore() ? candidate : current);
    }
    metrics.recordRepeatedPagesAvoided(chunks.size() - byPage.size());
    List<AgentMentionService.Citation> citations = new ArrayList<>(byPage.size());
    for (DocumentChunk chunk : byPage.values()) {
      String documentName =
          chunk.documentName() != null ? chunk.documentName() : "Documento de la cátedra";
      var excerpt = ExcerptExtractor.extract(
          chunk.contentText(), AgentMentionLimits.EXCERPT_MAX_CHARS, query);
      if (!excerpt.prose()) {
        metrics.recordExcerptWithoutProse(1);
      }
      metrics.recordCitationByPageType(chunk.pageType());
      citations.add(new AgentMentionService.Citation(chunk.documentId(), documentName,
          chunk.pageNumber(), chunk.chunkIndex(), excerpt.text(), chunk.pageType(),
          chunk.similarityScore()));
    }
    return citations;
  }
}
