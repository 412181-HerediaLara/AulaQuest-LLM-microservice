package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpStepImage;
import java.util.List;
import java.util.Objects;

/**
 * Una línea de un apartado del manual, en texto plano.
 *
 * @param label etiqueta de la línea, o null si no la tiene
 * @param text texto; vacío si solo abre una lista o un subtítulo
 * @param richText optional rich text
 * @param image optional image
 * @param children líneas de lista que dependen de esta
 */
public record HelpItem(String label, String text, List<HelpItem> children,
    String richText, HelpStepImage image) {

  /** Compatibility constructor.
   * @param labelParam existing label value
   * @param textParam existing text value
   * @param childrenParam existing children value
   */
  public HelpItem(String labelParam, String textParam, List<HelpItem> childrenParam) {
    this(labelParam, textParam, childrenParam, null, null);
  }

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
