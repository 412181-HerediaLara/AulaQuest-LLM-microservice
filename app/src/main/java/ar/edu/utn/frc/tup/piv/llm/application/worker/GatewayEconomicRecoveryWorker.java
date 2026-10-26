package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PhysicalAttemptPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCostLedgerPort;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.IntSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Recupera hechos técnicos, nunca reenvía ni resuelve dinero EXPOSED. */
@Component
@ConditionalOnProperty(prefix = "llm.gateway.economy", name = "recovery-enabled", havingValue = "true")
public final class GatewayEconomicRecoveryWorker {
  /** Cota del puerto canónico. */
  private static final int MAX_BATCH = 500;
  /** Frecuencia mínima para evitar un bucle de base de datos. */
  private static final long MIN_DELAY_MS = 1000;
  /** Diagnóstico sin secretos. */
  private static final Logger LOG = LoggerFactory.getLogger(GatewayEconomicRecoveryWorker.class);
  /** Pendientes físicos independientes. */
  private final PhysicalAttemptPort physical;
  /** Operaciones lógicas canónicas. */
  private final EconomicLedgerPort ledger;
  /** Métricas técnicas, no importes. */
  private final MeterRegistry meters;
  /** Lote máximo por fase y tick. */
  private final int batch;
  /** Evita superposición local; PostgreSQL arbitra entre instancias. */
  private final AtomicBoolean running = new AtomicBoolean();

  /** @param physicalParam bitácora física
   * @param ledgerParam ledger lógico
   * @param metersParam registro
   * @param batchParam lote 1–500
   * @param delayParam intervalo mínimo */
  public GatewayEconomicRecoveryWorker(PhysicalAttemptPort physicalParam, EconomicLedgerPort ledgerParam,
      MeterRegistry metersParam, @Value("${llm.gateway.economy.recovery-batch-size:100}") int batchParam,
      @Value("${llm.gateway.economy.recovery-delay-ms:30000}") long delayParam) {
    if (batchParam < 1 || batchParam > MAX_BATCH || delayParam < MIN_DELAY_MS) {
      throw new IllegalArgumentException("Recuperación económica: batch 1–500 y delay >= 1000 ms requeridos");
    }
    physical = physicalParam;
    ledger = ledgerParam;
    meters = metersParam;
    batch = batchParam;
  }

  /** Un fallo de una fase no impide recuperar la otra; el próximo tick reintenta SQL. */
  @Scheduled(fixedDelayString = "${llm.gateway.economy.recovery-delay-ms:30000}",
      initialDelayString = "${llm.gateway.economy.recovery-delay-ms:30000}")
  public void tick() {
    if (!running.compareAndSet(false, true)) {
      return;
    }
    try {
      recover("PHYSICAL", () -> physical.recoverPhysical(batch));
      recover("LOGICAL", () -> ledger.recover(batch));
      if (ledger instanceof ProviderCostLedgerPort costs) {
        recover("PROVIDER_COST", () -> costs.recoverRequests(batch));
      }
    } finally {
      running.set(false);
    }
  }

  private void recover(String phase, IntSupplier action) {
    try {
      int examined = action.getAsInt();
      meters.counter("llm.gateway.economy.recovery.examined", "phase", phase).increment(examined);
    } catch (RuntimeException failure) {
      meters.counter("llm.gateway.economy.recovery.failures", "phase", phase).increment();
      LOG.warn("AI_GATEWAY_RECOVERY_FAILED phase={} type={}", phase, failure.getClass().getSimpleName());
    }
  }
}
