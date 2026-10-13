package ar.edu.utn.frc.tup.piv.llm.adapter.out.generator;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.DraftProducerPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.generator.GenerationJobProperties;
import ar.edu.utn.frc.tup.piv.llm.application.service.generator.GenerationJobsEnabled;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationRequest;
import java.time.Duration;
import java.util.concurrent.locks.LockSupport;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Generador simulado de la primera entrega: no llama a ningún modelo ni guarda
 * contenido, solo deja que el pedido recorra sus estados. Una demora
 * configurable permite ver el estado generando. Lo reemplaza el generador real
 * cuando {@code llm.generator.jobs.producer=real}; no tiene efectos, así que es
 * idempotente por pedido y es el productor por defecto.
 */
@Component
@GenerationJobsEnabled
@ConditionalOnProperty(
    prefix = "llm.generator.jobs",
    name = "producer",
    havingValue = "simulated",
    matchIfMissing = true)
public class SimulatedDraftProducer implements DraftProducerPort {

  /** Demora de cada generación simulada. */
  private final Duration delay;

  /** @param propertiesParam configuración del trabajo de generación */
  public SimulatedDraftProducer(GenerationJobProperties propertiesParam) {
    this.delay = propertiesParam.getSimulatedDelay();
  }

  /** {@inheritDoc}. */
  @Override
  public void produce(GenerationRequest request) {
    long deadline = System.nanoTime() + delay.toNanos();
    long remaining = delay.toNanos();
    while (remaining > 0 && !Thread.currentThread().isInterrupted()) {
      LockSupport.parkNanos(remaining);
      remaining = deadline - System.nanoTime();
    }
  }
}
