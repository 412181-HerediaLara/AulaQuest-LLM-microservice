package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

/** Filtros del listado del corpus; {@code null} significa sin filtrar.
 * @param dataset set a listar
 * @param category categoría a listar
 * @param severity severidad esperada a listar */
public record CorpusFilter(
    CorpusDataset dataset, String category, ModerationSeverity severity) {
}
