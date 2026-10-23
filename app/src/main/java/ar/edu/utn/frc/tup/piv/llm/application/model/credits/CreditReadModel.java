package ar.edu.utn.frc.tup.piv.llm.application.model.credits;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCostLedgerPort.Balance;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Modelos internos de lectura; nunca se serializan como respuesta estudiantil. */
public final class CreditReadModel {
  private CreditReadModel() { }

  /** @param course cohorte
   * @param student alumno */
  public record Account(UUID course, UUID student) { }

  /** @param balance proyección del ledger
   * @param initialization estado sin inicialización automática
   * @param topUps recargas explícitas acumuladas
   * @param adjustments efecto firmado sobre saldo; null si el orden no acredita desglose
   * @param estimated evidencia vigente estimada
   * @param partial evidencia vigente parcial
   * @param pending retenciones con evidencia pendiente */
  public record Finance(Balance balance, String initialization, BigDecimal topUps, BigDecimal adjustments,
      boolean estimated, boolean partial, long pending) { }

  /** @param attempts filas atribuibles registradas
   * @param input total nullable si falta entrada
   * @param output total nullable si falta salida
   * @param knownInput subtotal disponible
   * @param knownOutput subtotal disponible
   * @param estimates contiene estimación
   * @param legacy contiene procedencia legacy
   * @param partial filas parcialmente conocidas
   * @param unknown filas sin tokens
   * @param pending autorizaciones aún pendientes */
  public record Usage(long attempts, Long input, Long output, long knownInput, long knownOutput,
      boolean estimates, boolean legacy, long partial, long unknown, long pending) { }

  /** @param account identidad autorizada
   * @param asOf reloj de lectura
   * @param finance importes canónicos
   * @param usage estadísticas independientes */
  public record Summary(Account account, Instant asOf, Finance finance, Usage usage) { }

  /** @param attempt intento
   * @param operation operación
   * @param source procedencia registrada
   * @param actor actor solo administrativo
   * @param requestId correlación administrativa
   * @param traceparent correlación administrativa */
  public record Origin(UUID attempt, UUID operation, String source, UUID actor, String requestId, String traceparent) { }

  /** @param id identidad estable con namespace
   * @param at fecha registrada
   * @param kind naturaleza
   * @param posted efecto antes de reservas, nullable
   * @param original reserva inicial nullable
   * @param held retención actual nullable
   * @param closedAt cierre registrado nullable
   * @param quality procedencia
   * @param late posterior al cierre registrado
   * @param origin datos administrativos */
  public record Movement(String id, Instant at, String kind, BigDecimal posted, BigDecimal original,
      BigDecimal held, Instant closedAt, String quality, boolean late, Origin origin) { }

  /** @param asOf marca de lectura
   * @param items página
   * @param nextCursor cursor exclusivo nullable */
  public record History(Instant asOf, List<Movement> items, String nextCursor) { }

  /** @param provider protocolo persistido
   * @param model modelo persistido
   * @param deployment destino persistido
   * @param credentialScope ámbito, no pagador */
  public record Target(String provider, String model, UUID deployment, String credentialScope) { }

  /** @param input tarifa de entrada
   * @param output tarifa de salida
   * @param source origen del snapshot
   * @param effectiveFrom vigencia inicial registrada */
  public record Price(BigDecimal input, BigDecimal output, String source, Instant effectiveFrom) { }

  /** @param input tokens de entrada
   * @param output tokens de salida
   * @param quality procedencia del uso
   * @param cost costo físico nullable
   * @param costQuality procedencia del costo
   * @param outcome resultado técnico
   * @param attemptState estado de observación */
  public record Physical(Integer input, Integer output, String quality, BigDecimal cost, String costQuality,
      String outcome, String attemptState) { }

  /** @param mode modo lógico nullable
   * @param student pagador financiero nullable
   * @param posted cargo por intento, null si no aplica
   * @param count revisiones registradas */
  public record Link(String mode, UUID student, BigDecimal posted, long count) { }

  /** @param id intento
   * @param at fecha original
   * @param sequence secuencia física nullable
   * @param domain dominio
   * @param attributedUser usuario del contexto, no necesariamente pagador
   * @param course cohorte
   * @param target destino
   * @param price snapshot
   * @param physical evidencia
   * @param link vínculo económico
   * @param origin correlación */
  public record Call(UUID id, Instant at, Integer sequence, String domain, UUID attributedUser, UUID course,
      Target target, Price price, Physical physical, Link link, Origin origin) { }

  /** @param asOf marca de lectura
   * @param items página física
   * @param nextCursor cursor exclusivo nullable */
  public record Calls(Instant asOf, List<Call> items, String nextCursor) { }
}
