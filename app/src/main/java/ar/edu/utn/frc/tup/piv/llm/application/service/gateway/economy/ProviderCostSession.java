package ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.PhysicalAttemptPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCostLedgerPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicMoney;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicBoolean;

/** Capacidad de solicitud; jamás comparte ordinales entre ramas concurrentes. */
public final class ProviderCostSession {
  /** Mismo ledger del registro físico. */
  private final ProviderCostLedgerPort ledger;
  /** Permiso que no se publica ni se renueva. */
  private final ProviderCostLedgerPort.Claim claim;
  /** Plazo persistido y máximo de todos los intentos. */
  private final Instant deadline;
  /** El filtro nuevo no cambia el recorrido Tutor histórico. */
  private final boolean candidatePreview;
  /** Motivos de descarte; solo se convierten en error si se agota la cadena. */
  private final AtomicBoolean unaffordable = new AtomicBoolean();
  /** Hubo una alternativa sin binding financiero. */
  private final AtomicBoolean unpriced = new AtomicBoolean();
  /** Primer rechazo: no se oculta si un consumidor degrada una excepción. */
  private final AtomicReference<EconomicFailure> rejection = new AtomicReference<>();

  /** @param ledgerParam ledger
   * @param claimParam capacidad
   * @param deadlineParam plazo */
  public ProviderCostSession(ProviderCostLedgerPort ledgerParam, ProviderCostLedgerPort.Claim claimParam, Instant deadlineParam) {
    this(ledgerParam, claimParam, deadlineParam, false);
  }

  /** @param ledgerParam ledger
   * @param claimParam permiso
   * @param deadlineParam plazo
   * @param previewParam filtro multidominio */
  public ProviderCostSession(ProviderCostLedgerPort ledgerParam, ProviderCostLedgerPort.Claim claimParam,
      Instant deadlineParam, boolean previewParam) {
    ledger = ledgerParam;
    claim = claimParam;
    deadline = deadlineParam;
    candidatePreview = previewParam;
  }

  /** @param maximum cota verificada
   * @return snapshot orientativo; no sustituye authorize */
  public boolean canAfford(BigDecimal maximum) {
    throwIfRejected();
    boolean allowed = !candidatePreview || ledger.capacity(claim).compareTo(maximum) >= 0;
    if (!allowed) {
      unaffordable.set(true);
    }
    return allowed;
  }

  /** @return si este recorrido adoptó el filtro previo nuevo */
  public boolean filtersCandidates() {
    return candidatePreview;
  }

  /** Registra descarte por precio sin impedir probar otra alternativa segura. */
  public void unpricedCandidate() {
    if (candidatePreview) {
      unpriced.set(true);
    }
  }

  /** Al agotar candidatos, no convierte un rechazo monetario en fallback pedagógico. */
  public void requireEconomicCandidate() {
    EconomicFailure failure = unaffordable.get() ? new EconomicFailure(EconomicFailure.Reason.INSUFFICIENT_BALANCE)
        : unpriced.get() ? new EconomicFailure(EconomicFailure.Reason.MISSING_CONFIGURATION) : null;
    if (failure != null) {
      reject(failure);
      throw failure;
    }
  }

  /** @param request intento físico
   * @param maximumUsd cota de costo verificada
   * @return primera autorización */
  public boolean authorize(PhysicalAttemptPort.Request request, BigDecimal maximumUsd) {
    throwIfRejected();
    // Acotar el plazo no cambia de quién es la llamada: sin la organización, el uso
    // sin curso de este camino facturable quedaba fuera de los informes.
    var bounded = new PhysicalAttemptPort.Request(request.operation(), request.attempt(),
        request.deadline().isAfter(deadline) ? deadline : request.deadline(), request.organizationId());
    try {
      return ledger.authorize(claim, bounded, EconomicMoney.nonNegative(maximumUsd));
    } catch (EconomicFailure failure) {
      reject(failure);
      throw failure;
    }
  }

  /** Conserva lease/fencing aunque el motor local no necesite dinero.
   * @param physical escritor único del hecho físico
   * @param request intento local acreditado por el runtime
   * @return primera preparación, sin retención ni tarifa ficticia */
  public boolean observeNonBillable(PhysicalAttemptPort physical, PhysicalAttemptPort.Request request) {
    throwIfRejected();
    // Verifica claim/cierre con reloj DB, sin exigir dinero al cómputo local.
    ledger.capacity(claim);
    return physical.prepare(new PhysicalAttemptPort.Request(request.operation(), request.attempt(),
        request.deadline().isAfter(deadline) ? deadline : request.deadline(), request.organizationId()));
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
