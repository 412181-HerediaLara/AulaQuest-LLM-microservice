package ar.edu.utn.frc.tup.piv.llm.application.worker;

import java.util.List;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.stereotype.Component;

/** Impide habilitar recuperación sin infraestructura para ejecutar sus ticks. */
@Component
@ConditionalOnProperty(prefix = "llm.gateway.economy", name = "recovery-enabled", havingValue = "true")
public final class GatewayEconomicRecoveryReadiness implements SmartInitializingSingleton {
  /** Procesadores de @Scheduled registrados por el contexto, sin crear schedulers. */
  private final List<ScheduledAnnotationBeanPostProcessor> processors;

  /** @param processorsParam infraestructura existente de scheduling */
  public GatewayEconomicRecoveryReadiness(List<ScheduledAnnotationBeanPostProcessor> processorsParam) {
    processors = List.copyOf(processorsParam);
  }

  @Override
  public void afterSingletonsInstantiated() {
    if (processors.isEmpty()) {
      throw new IllegalStateException("llm.gateway.economy.recovery-enabled=true requiere infraestructura @EnableScheduling");
    }
  }
}
