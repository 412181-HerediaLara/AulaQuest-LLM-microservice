package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

/** Cantidad de casos de una categoría en cada set.
 * @param category categoría del corpus
 * @param calibration casos del set de calibración
 * @param golden casos del golden set */
public record CorpusCategoryCount(String category, long calibration, long golden) {
}
