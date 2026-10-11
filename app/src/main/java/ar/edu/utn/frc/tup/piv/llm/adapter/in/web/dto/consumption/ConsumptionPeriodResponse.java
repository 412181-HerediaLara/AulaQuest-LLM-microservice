package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption;

import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import java.time.LocalDate;

/** Periodo consultado, en dias UTC y con ambos extremos incluidos.
 * @param from primer dia
 * @param to ultimo dia */
public record ConsumptionPeriodResponse(LocalDate from, LocalDate to) {

  /** @param filter filtro con el que se consulto
   * @return el periodo de ese filtro */
  public static ConsumptionPeriodResponse of(ConsumptionFilter filter) {
    return new ConsumptionPeriodResponse(filter.from(), filter.to());
  }
}
