package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.math.BigDecimal;
import java.util.UUID;

/**
 * Ledger del tope de respaldo a la key de la organización (C7): reserva
 * atómica, liberación si la llamada no generó y ajuste al costo real.
 * Un tope vive por (organización, curso, función, período).
 */
public interface FallbackSpendPort {
  /**
   * @param key organización, curso, función y período
   * @param cap tope en USD del período
   * @return lo que todavía se puede reservar: tope menos gastado y reservado
   */
  BigDecimal available(Key key, BigDecimal cap);

  /**
   * Reserva atómica: {@code UPDATE ... WHERE spent + reserved + amount <= cap}.
   *
   * @param key organización, curso, función y período
   * @param cap tope en USD del período
   * @param amount monto a reservar
   * @return si la reserva entró; falso deja el ledger como estaba
   */
  boolean reserve(Key key, BigDecimal cap, BigDecimal amount);

  /**
   * La llamada no generó: devuelve la reserva sin cobrarla.
   *
   * @param key organización, curso, función y período
   * @param amount monto reservado
   */
  void release(Key key, BigDecimal amount);

  /**
   * La llamada terminó: reemplaza la reserva por el costo real. Ante un
   * timeout o un resultado incierto se llama con {@code actual == reserved}.
   *
   * @param key organización, curso, función y período
   * @param reserved monto que se había reservado
   * @param actual costo real a cobrar
   */
  void settle(Key key, BigDecimal reserved, BigDecimal actual);

  /**
   * @param organizationId organización dueña del curso
   * @param courseCohortId curso
   * @param function función cuya política fija el tope
   * @param periodKey período: {@code 2026-11}, {@code 2026-W46} o {@code COURSE}
   */
  record Key(UUID organizationId, UUID courseCohortId, ModelFunction function, String periodKey) { }
}
