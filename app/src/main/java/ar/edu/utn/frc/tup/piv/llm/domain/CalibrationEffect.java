package ar.edu.utn.frc.tup.piv.llm.domain;

import java.math.BigDecimal;
import java.util.Objects;

/** Comparación de las mismas referencias con y sin el paquete docente. */
public final class CalibrationEffect {
  private CalibrationEffect() { }

  /** Medición de una variante de la corrida.
   * @param distance error medio respecto de la referencia
   * @param levelAgreement fracción de niveles coincidentes, o null sin
   *     anclas comparables */
  public record Measurement(BigDecimal distance, BigDecimal levelAgreement) {
    /** Rechaza mediciones fuera de rango. */
    public Measurement {
      Objects.requireNonNull(distance, "distance");
      if (distance.signum() < 0 || (levelAgreement != null
          && (levelAgreement.signum() < 0 || levelAgreement.compareTo(BigDecimal.ONE) > 0))) {
        throw new IllegalArgumentException("Medición de efecto fuera de rango");
      }
    }
  }

  /** Resultado de la comparación; una diferencia negativa reduce la distancia.
   * @param withPackage medición con el paquete
   * @param withoutPackage medición sin el paquete
   * @param difference distancia con menos distancia sin
   * @param verdict dirección del efecto */
  public record Result(Measurement withPackage, Measurement withoutPackage,
      BigDecimal difference, Verdict verdict) { }

  /** Dirección de la distancia respecto de la referencia. */
  public enum Verdict {
    /** El paquete reduce el error. */
    ACERCA,
    /** El paquete deja el error igual. */
    SIN_EFECTO,
    /** El paquete aumenta el error. */
    ALEJA
  }

  /** Compara el error de ambas variantes sin afectar el veredicto de calibración.
   * @param withPackage medición con el paquete
   * @param withoutPackage medición sin el paquete
   * @return comparación y veredicto */
  public static Result compare(Measurement withPackage, Measurement withoutPackage) {
    return compare(withPackage, withoutPackage, BigDecimal.ZERO);
  }

  /** Compara con tolerancia: una diferencia que no la supera es ruido.
   * @param withPackage medición con el paquete
   * @param withoutPackage medición sin el paquete
   * @param tolerance diferencia absoluta máxima que vale SIN_EFECTO
   * @return comparación y veredicto */
  public static Result compare(Measurement withPackage, Measurement withoutPackage, BigDecimal tolerance) {
    Objects.requireNonNull(withPackage, "withPackage");
    Objects.requireNonNull(withoutPackage, "withoutPackage");
    Objects.requireNonNull(tolerance, "tolerance");
    if (tolerance.signum() < 0) {
      throw new IllegalArgumentException("La tolerancia del efecto no puede ser negativa");
    }
    BigDecimal difference = withPackage.distance().subtract(withoutPackage.distance());
    Verdict verdict = difference.abs().compareTo(tolerance) <= 0 ? Verdict.SIN_EFECTO
        : difference.signum() < 0 ? Verdict.ACERCA : Verdict.ALEJA;
    return new Result(withPackage, withoutPackage, difference, verdict);
  }
}
