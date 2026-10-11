package ar.edu.utn.frc.tup.piv.llm.moderation.application.dto;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusCase;

/** Resultado del alta de un caso al golden.
 * @param corpusCase el caso guardado
 * @param goldenVersion versión nueva del golden
 * @param corpusVersion versión del corpus tras el cambio */
public record GoldenWrite(CorpusCase corpusCase, int goldenVersion, int corpusVersion) {
}
