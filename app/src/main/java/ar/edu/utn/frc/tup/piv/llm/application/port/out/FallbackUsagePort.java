package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Lectura del uso del respaldo con la key de la organización. Nunca escribe. */
public interface FallbackUsagePort {
  /**
   * @param organizationId organización del request
   * @param function función en minúsculas, o {@code null}
   * @param from inicio inclusivo de la actividad del ledger, o {@code null}
   * @param toExclusive fin exclusivo de la actividad, o {@code null}
   * @return una fila por curso, función y período
   */
  List<Row> usage(UUID organizationId, String function, Instant from, Instant toExclusive);

  /**
   * @param function función en minúsculas, como la guarda el ledger
   * @param courseId curso
   * @param period período del tope: 2026-11, 2026-W46 o COURSE
   * @param callsFallback llamadas ORG_FALLBACK en el período
   * @param spentUsd gasto liquidado, sin la reserva en vuelo
   * @param capUsd tope configurado, o {@code null}
   */
  record Row(String function, UUID courseId, String period, long callsFallback, BigDecimal spentUsd,
      BigDecimal capUsd) { }
}
