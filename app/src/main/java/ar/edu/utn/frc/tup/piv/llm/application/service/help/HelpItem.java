package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpStepImage;
import java.util.List;
import java.util.Objects;

// Una línea de un apartado del manual, en texto plano: etiqueta (o null),
// texto (vacío si solo abre una lista), hijos, texto enriquecido e imagen
// opcionales.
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
