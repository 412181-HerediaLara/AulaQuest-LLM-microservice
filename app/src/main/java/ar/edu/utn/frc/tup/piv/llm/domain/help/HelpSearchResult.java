package ar.edu.utn.frc.tup.piv.llm.domain.help;

import java.util.UUID;

// Resultado de búsqueda vectorial: fragmento, manual, página y similitud
// coseno entre 0.0 y 1.0.
public record HelpSearchResult(
    UUID chunkId,
    UUID manualId,
    int pageNumber,
    int chunkIndex,
    String content,
    HelpSectionRef section,
    double similarity) {
}
