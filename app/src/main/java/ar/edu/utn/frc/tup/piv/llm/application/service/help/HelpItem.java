package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import java.util.List;
import java.util.Objects;

/**
 * Una línea de un apartado del manual, en texto plano.
 *
 * @param label etiqueta de la línea, o null si no la tiene
 * @param text texto; vacío si solo abre una lista o un subtítulo
 * @param children líneas de lista que dependen de esta
 */
public record HelpItem(String label, String text, List<HelpItem> children) {

  /** Los hijos son obligatorios: una lista vacía si no tiene. */
  public HelpItem {
    Objects.requireNonNull(children, "children es obligatorio");
  }

  /**
   * @param text texto de una línea sin etiqueta ni hijos
   * @return ítem plano
   */
  static HelpItem plain(String text) {
    return new HelpItem(null, text, List.of());
  }
}
