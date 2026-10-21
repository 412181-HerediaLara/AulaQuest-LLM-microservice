package ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.PhysicalAttemptPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCostLedgerPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicMoney;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;

/** Capacidad de solicitud; jamás comparte ordinales entre ramas concurrentes. */
public final class ProviderCostSession {
  /** Mismo ledger del registro físico. */
  private final ProviderCostLedgerPort ledger;
  /** Permiso que no se publica ni se renueva. */
  private final ProviderCostLedgerPort.Claim claim;
  /** Plazo persistido y máximo de todos los intentos. */
  private final Instant deadline;
  /** Primer rechazo: no se oculta si un consumidor degrada una excepción. */
  private final AtomicReference<EconomicFailure> rejection = new AtomicReference<>();

  /** @param ledgerParam ledger
   * @param claimParam capacidad
   * @param deadlineParam plazo */
  public ProviderCostSession(ProviderCostLedgerPort ledgerParam, ProviderCostLedgerPort.Claim claimParam, Instant deadlineParam) {
    ledger = ledgerParam;
    claim = claimParam;
    deadline = deadlineParam;
  }

  /** @param request intento físico
   * @param maximumUsd cota de costo verificada
   * @return primera autorización */
  public boolean authorize(PhysicalAttemptPort.Request request, BigDecimal maximumUsd) {
    throwIfRejected();
    var bounded = new PhysicalAttemptPort.Request(request.operation(), request.attempt(),
        request.deadline().isAfter(deadline) ? deadline : request.deadline());
    try {
      return ledger.authorize(claim, bounded, EconomicMoney.nonNegative(maximumUsd));
    } catch (EconomicFailure failure) {
      reject(failure);
      throw failure;
    }
  }

  /** @param failure rechazo económico, no fallo del proveedor */
  public void reject(EconomicFailure failure) {
    rejection.compareAndSet(null, failure);
  }

  /** No deja que el fallback convierta un rechazo financiero en éxito. */
  public void throwIfRejected() {
    var failure = rejection.get();
    if (failure != null) {
      throw failure;
    }
  }

  /** No devuelve retenciones de despachos efectuados. */
  public void finish() {
    ledger.finish(claim);
  }
}
