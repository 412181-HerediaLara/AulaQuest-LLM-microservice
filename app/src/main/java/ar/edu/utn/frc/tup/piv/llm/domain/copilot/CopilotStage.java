package ar.edu.utn.frc.tup.piv.llm.domain.copilot;

/**
 * Etapas de la sesión del copiloto de calibración, en orden. El código decide
 * si una etapa está completa; el modelo solo propone. {@link #DONE} (entregado)
 * y {@link #ABANDONED} (descartado) son terminales: una sesión en esas etapas
 * no admite más turnos.
 */
public enum CopilotStage {
  /** Curso o desafío definido. */
  SCOPE,
  /** Entre una y cinco dimensiones con nombre y peso. */
  FOCUS,
  /** Cada dimensión con criterio. */
  CRITERIA,
  /** Decisión sobre skills. */
  SKILLS,
  /** Seis a doce casos con cobertura por nivel y notas confirmadas por el docente. */
  CASES,
  /** Ensayo de cada caso o salteo explícito. */
  REHEARSAL,
  /** Resumen aprobado por el docente. */
  SUMMARY,
  /** Entregado al servicio de borradores (terminal). */
  DONE,
  /** Descartado por el docente (terminal). */
  ABANDONED;

  /** @return {@code true} si la sesión no admite más turnos (DONE o ABANDONED) */
  public boolean isTerminal() {
    return this == DONE || this == ABANDONED;
  }
}
