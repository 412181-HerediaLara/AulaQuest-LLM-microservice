package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpBlockType;

/**
 * Lo que se entiende de una pregunta, sin IA.
 *
 * @param exploration true si pide saber qué se puede hacer
 * @param block apartado pedido, o null si no se nota
 * @param featureNumber clave escrita en la pregunta (ej. 12.2), o null
 * @param topicalWords palabras que nombran un tema
 */
public record HelpQuestion(
    boolean exploration, HelpBlockType block, String featureNumber, int topicalWords) {
}
