package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.util.UUID;

/** Sugerencia del buscador del corpus: un caso que contiene lo escrito.
 * @param id identificador del caso
 * @param caseRef referencia legible: c-001, g-001...
 * @param dataset set al que pertenece
 * @param category categoría del corpus
 * @param snippet comienzo del mensaje, recortado */
public record CorpusSuggestion(
    UUID id, String caseRef, CorpusDataset dataset, String category,
    String snippet) {
}
