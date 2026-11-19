package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationProviderReply;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayBudgetPort;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/** Uso medido de la corrida: llamadas al proveedor y respuestas recibidas,
 * incluidas las que luego fallan al validar el formato, más el reloj del tope
 * de tiempo. El reloj arranca con la primera llamada. */
final class CalibrationUsage {
  /** Reloj que mide el tope de tiempo. */
  private final Clock clock;
  /** Tope de tiempo de la corrida desde la primera llamada. */
  private final Duration budget;
  /** Instante de la primera llamada, o nulo si todavía no se llamó. */
  private Instant startedAt;
  /** Cantidad de llamadas iniciadas al proveedor, falladas o no. */
  private int started;
  /** Cantidad de respuestas recibidas del proveedor. */
  private int calls;
  /** Tokens reportados en las respuestas. */
  private long tokens;
  /** Fingerprint de la última respuesta de cada miembro del equipo. */
  private final java.util.Map<java.util.UUID, String> memberFingerprints = new java.util.HashMap<>();

  CalibrationUsage(Clock clockParam, Duration budgetParam) {
    this.clock = clockParam;
    this.budget = budgetParam;
  }

  /** Anota el fingerprint con que respondió un miembro del equipo.
   * @param deploymentId deployment del miembro
   * @param fingerprint fingerprint del proveedor, o nulo si no lo informó */
  synchronized void memberFingerprint(java.util.UUID deploymentId, String fingerprint) {
    if (fingerprint != null) {
      memberFingerprints.put(deploymentId, fingerprint);
    }
  }

  /** @param deploymentId deployment del miembro
   * @return el último fingerprint con que respondió, o nulo */
  synchronized String memberFingerprint(java.util.UUID deploymentId) {
    return memberFingerprints.get(deploymentId);
  }

  synchronized void record(CalibrationProviderReply reply) {
    calls++;
    tokens += (long) reply.inputTokens() + reply.outputTokens();
  }

  /** Marca el inicio de una llamada; la primera arranca el reloj del tope. */
  synchronized void startInvocation() {
    if (startedAt == null) {
      startedAt = clock.instant();
    }
    started++;
  }

  /** @return true si ya se superó el tope de tiempo desde la primera llamada
   */
  synchronized boolean budgetSpent() {
    return startedAt != null && Duration.between(startedAt, clock.instant()).compareTo(budget) > 0;
  }

  /** @return instante en que vence el tope de tiempo, o nulo si todavía no empezó */
  synchronized Instant deadline() {
    return startedAt == null ? null : startedAt.plus(budget);
  }

  /** @return cantidad de llamadas iniciadas al proveedor */
  synchronized int invocationCount() {
    return started;
  }

  synchronized GatewayBudgetPort.Usage total() {
    return new GatewayBudgetPort.Usage(calls, tokens, CalibrationQuotaReservation.costOf(calls));
  }
}
