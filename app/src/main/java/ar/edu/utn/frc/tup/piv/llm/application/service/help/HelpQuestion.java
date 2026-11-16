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

  /**
   * «2» no dice qué se quería saber: se conserva lo que pidió la pregunta
   * original.
   *
   * @param intent apartado de la pregunta original, o null
   * @return pregunta con ese apartado si no traía uno propio
   */
  HelpQuestion withIntent(HelpBlockType intent) {
    return block != null || intent == null
        ? this : new HelpQuestion(exploration, intent, featureNumber, topicalWords);
  }

  /**
   * La intención viaja junto a las opciones pendientes, en la columna
   * existente y sin migración.
   *
   * @return sufijo para las opciones pendientes, vacío sin apartado
   */
  String intentSuffix() {
    return block == null ? "" : "|" + block.name();
  }
}
