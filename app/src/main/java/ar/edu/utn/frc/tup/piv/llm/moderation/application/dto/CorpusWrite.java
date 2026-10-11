package ar.edu.utn.frc.tup.piv.llm.moderation.application.dto;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusCase;

/** Resultado de un alta, edición o baja.
 * @param corpusCase el caso resultante (el borrado, en una baja)
 * @param version versión del corpus tras el cambio */
public record CorpusWrite(CorpusCase corpusCase, int version) {
}
