package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.util.Map;

/** Pedido de corrección del docente, tal como llega.
 * @param origin motivo de la revisión
 * @param outcome corregida o mantenida
 * @param proposed nota y dimensiones nuevas; {@code null} si se mantiene
 * @param reason motivo escrito */
public record CorrectionCommand(
    CorrectionOrigin origin, CorrectionOutcome outcome, Proposed proposed, String reason) {

  /** @param score nota total nueva
   * @param dimensions puntaje nuevo por clave de dimensión */
  public record Proposed(Integer score, Map<String, Integer> dimensions) { }
}
