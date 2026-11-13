package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpBlockType;
import java.util.List;

// Una guía del manual con sus apartados partidos en ítems, la ruta de
// navegación y las guías relacionadas que existen en el mismo manual.
public record HelpFeatureDetail(
    String number,
    String title,
    String route,
    String purpose,
    Group group,
    HelpManualInfo manual,
    List<String> location,
    List<Block> blocks,
    List<Reference> references) {

  /**
   * @param number número del capítulo
   * @param title título del capítulo
   */
  public record Group(int number, String title) {
  }

  /**
   * @param type apartado
   * @param page página del PDF donde empieza
   * @param items líneas del apartado
   */
  public record Block(HelpBlockType type, int page, List<HelpItem> items) {
  }

  /**
   * @param number clave de la guía citada
   * @param title título de la guía citada
   */
  public record Reference(String number, String title) {
  }
}
