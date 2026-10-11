package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.util.List;

/** Página de casos del corpus.
 * @param items casos de la página
 * @param total cantidad de casos que cumplen el filtro */
public record CorpusPage(List<CorpusCase> items, long total) {
}
