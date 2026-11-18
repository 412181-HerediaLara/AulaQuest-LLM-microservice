package ar.edu.utn.frc.tup.piv.llm.application.parameter;

import ar.edu.utn.frc.tup.piv.llm.domain.scoring.StagedScoringRule;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** @param initialCalls llamadas de la primera tanda, 2 a 5
 * @param maxCalls tope de llamadas por caso, de initialCalls a 5
 * @param agreementFinal diferencia máxima de la nota final, 0 a 100
 * @param agreementDimension diferencia máxima por dimensión, 0 a 100 */
// Regla escalonada de la calibración y del perfil de evaluación
// (llm.calibration.staged.*): se hacen initialCalls llamadas y, solo si el
// modelo no coincide consigo mismo, hasta maxCalls y la mediana.
@ConfigurationProperties(prefix = "llm.calibration.staged")
public record StagedScoringProperties(@DefaultValue("2") int initialCalls,
    @DefaultValue("5") int maxCalls, @DefaultValue("10") int agreementFinal,
    @DefaultValue("20") int agreementDimension) {

  /** Cantidad mínima de llamadas iniciales. */
  private static final int MIN_INITIAL = 2;
  /** Cantidad máxima de llamadas por caso. */
  private static final int MAX_CALLS = 5;
  /** Acuerdo máximo configurable, en puntos. */
  private static final int MAX_AGREEMENT = 100;

  /** Rechaza valores fuera de rango. */
  public StagedScoringProperties {
    if (initialCalls < MIN_INITIAL || initialCalls > MAX_CALLS) {
      throw new IllegalArgumentException(
          "llm.calibration.staged.initial-calls debe estar entre 2 y 5");
    }
    if (maxCalls < initialCalls || maxCalls > MAX_CALLS) {
      throw new IllegalArgumentException(
          "llm.calibration.staged.max-calls debe estar entre initial-calls y 5");
    }
    if (agreementFinal < 0 || agreementFinal > MAX_AGREEMENT
        || agreementDimension < 0 || agreementDimension > MAX_AGREEMENT) {
      throw new IllegalArgumentException(
          "llm.calibration.staged.agreement-* debe estar entre 0 y 100");
    }
  }

  /** @param doubtSpread dispersión por dimensión que vuelve dudosa la nota
   * @return la regla con estos valores */
  public StagedScoringRule toRule(int doubtSpread) {
    return new StagedScoringRule(initialCalls, maxCalls, agreementFinal,
        agreementDimension, doubtSpread);
  }
}
