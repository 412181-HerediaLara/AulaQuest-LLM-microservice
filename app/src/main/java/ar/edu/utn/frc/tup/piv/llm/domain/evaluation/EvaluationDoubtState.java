package ar.edu.utn.frc.tup.piv.llm.domain.evaluation;

import java.util.EnumSet;
import java.util.Set;

/** Estado de la duda de la IA sobre la nota de un intento. */
public enum EvaluationDoubtState {
  /** Nota retenida: espera al docente o al vencimiento del plazo. */
  UNDER_REVIEW,
  /** El docente confirmó la nota de la IA. */
  CONFIRMED,
  /** El docente corrigió la nota. */
  CORRECTED,
  /** Venció el plazo y se liberó la nota de la IA sin revisar. */
  AUTO_RELEASED,
  /** No se retuvo por falta de margen; la duda sigue visible al docente. */
  NOT_HELD;

  /** @return estados a los que puede pasar una duda en este estado */
  public Set<EvaluationDoubtState> allowedTargets() {
    return this == UNDER_REVIEW
        ? EnumSet.of(CONFIRMED, CORRECTED, AUTO_RELEASED)
        : EnumSet.noneOf(EvaluationDoubtState.class);
  }

  /** @param target estado destino
   * @return {@code true} si la transición es válida */
  public boolean canTransitionTo(EvaluationDoubtState target) {
    return allowedTargets().contains(target);
  }

  /** @return {@code true} si la duda ya no puede cambiar */
  public boolean isTerminal() {
    return this != UNDER_REVIEW;
  }

  /** @return {@code true} si resolverla exige un docente identificado */
  public boolean resolvedByTeacher() {
    return this == CONFIRMED || this == CORRECTED;
  }
}
