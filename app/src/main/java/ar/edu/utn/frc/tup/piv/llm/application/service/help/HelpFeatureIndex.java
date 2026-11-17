package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import java.util.List;

/**
 * Índice de las funcionalidades del manual activo, agrupadas por capítulo.
 *
 * @param manual manual vigente, o null si no hay uno activo
 * @param groups capítulos con sus funcionalidades, en el orden del manual
 */
public record HelpFeatureIndex(HelpManualInfo manual, List<Group> groups) {

  /**
   * @param number número del capítulo
   * @param title título del capítulo
   * @param features funcionalidades del capítulo
   */
  public record Group(int number, String title, List<Feature> features) {
  }

  /**
   * @param number clave de la funcionalidad (ej. 12.3)
   * @param title título
   * @param purpose propósito, en texto plano
   */
  public record Feature(String number, String title, String purpose) {
  }
}
