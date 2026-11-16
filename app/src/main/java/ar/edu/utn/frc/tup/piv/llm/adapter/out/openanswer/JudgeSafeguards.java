package ar.edu.utn.frc.tup.piv.llm.adapter.out.openanswer;

import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.AiCorrectionUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.RubricEvaluation;
import java.util.function.Supplier;

/** Resguardos del corrector con IA. */
final class JudgeSafeguards {
  private JudgeSafeguards() {
  }

  // Cualquier falla del camino con IA sale como no disponible, sin su detalle;
  // si la cortó la política de la organización, con su motivo (4.70.0).
  /** @param <T> resultado de la evaluación
   * @param evaluation camino con IA
   * @return el resultado de la evaluación
   * @throws AiCorrectionUnavailableException si el camino falla */
  static <T> T unavailableOnFailure(Supplier<T> evaluation) {
    try {
      return evaluation.get();
    } catch (RuntimeException failure) {
      throw new AiCorrectionUnavailableException(
          "Evaluación con rúbrica no disponible (" + failure.getClass().getSimpleName() + ")", failure,
          PolicyUnavailableReason.of(failure));
    }
  }

  // Una justificación larga no invalida una evaluación ya pagada: se acorta
  // al máximo del dominio, porque un UNAVAILABLE haría pagar cada reintento.
  // Se cuenta en code points, como el dominio: no parte un emoji a la mitad.
  /** @param justification texto de la justificación
   * @return la justificación, acortada si pasa el máximo */
  static String capped(String justification) {
    int max = RubricEvaluation.JUSTIFICATION_MAX_CHARS;
    return justification.codePointCount(0, justification.length()) <= max
        ? justification
        : justification.substring(0, justification.offsetByCodePoints(0, max)).strip();
  }
}
