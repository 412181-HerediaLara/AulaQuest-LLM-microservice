package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto;

import ar.edu.utn.frc.tup.piv.llm.application.model.AssignmentWarning;

/** Advertencia que acompaña a una asignación válida sin bloquearla.
 * @param code identificador estable para que el front elija su texto
 * @param message explicación en español para quien administra */
public record AssignmentWarningView(String code, String message) {
  /** @param warning advertencia de la aplicación, o nulo
   * @return su vista, o nulo si no hay advertencia */
  public static AssignmentWarningView of(AssignmentWarning warning) {
    return warning == null ? null : new AssignmentWarningView(warning.code(), warning.message());
  }
}
