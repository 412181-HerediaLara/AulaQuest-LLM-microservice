package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

/** Un cambio del golden entre dos versiones. Nunca lleva el texto del mensaje.
 * @param caseRef referencia del caso (g-001...)
 * @param kind qué pasó con el caso
 * @param from severidad antes, {@code null} si el caso es nuevo
 * @param to severidad después, {@code null} si el caso salió */
public record GoldenChange(
    String caseRef, Kind kind, ModerationSeverity from, ModerationSeverity to) {

  /** Tipo de cambio. */
  public enum Kind {
    /** El caso entró al golden. */
    ADDED,
    /** El caso salió del golden. */
    REMOVED,
    /** El caso cambió de severidad. */
    RELABELED
  }
}
