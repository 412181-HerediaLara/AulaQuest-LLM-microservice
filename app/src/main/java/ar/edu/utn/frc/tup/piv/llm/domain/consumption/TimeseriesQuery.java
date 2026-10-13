package ar.edu.utn.frc.tup.piv.llm.domain.consumption;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;

/** Consulta de evolucion del consumo: rango, agrupacion y dominio opcional.
 * El rango no puede superar los 12 meses.
 * @param filter rango y cursos sin IA
 * @param granularity agrupacion de los puntos
 * @param domain dominio al que se acota, o {@code null} para el total */
public record TimeseriesQuery(
    ConsumptionFilter filter, Granularity granularity, AiCallDomain domain) {

  /** Meses maximos que abarca el rango. */
  public static final int MAX_MONTHS = 12;

  /** Valida el largo del rango. */
  public TimeseriesQuery {
    var lastAllowedDay = filter.from().plusMonths(MAX_MONTHS).minusDays(1);
    if (filter.to().isAfter(lastAllowedDay)) {
      throw new InvalidConsumptionParameterException(
          "to", "el rango no puede superar los " + MAX_MONTHS + " meses");
    }
  }
}
