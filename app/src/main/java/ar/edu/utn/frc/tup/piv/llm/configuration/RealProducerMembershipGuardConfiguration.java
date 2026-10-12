package ar.edu.utn.frc.tup.piv.llm.configuration;

import ar.edu.utn.frc.tup.piv.llm.application.service.generator.GenerationJobsEnabled;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Impide arrancar con el productor real y el control por cohorte apagado:
 * cualquier PROFESSOR consumiría modelo sobre cualquier cohorte. Solo existe
 * con el trabajo de generación encendido y el productor {@code real}.
 */
@Configuration
@GenerationJobsEnabled
@ConditionalOnProperty(prefix = "llm.generator.jobs", name = "producer", havingValue = "real")
public class RealProducerMembershipGuardConfiguration {

  /**
   * Verifica al arrancar que el control por cohorte esté activo.
   *
   * @param requireMembership valor de {@code llm.generator.require-membership}
   * @return marca de que el control se verificó al arrancar
   */
  @Bean
  RealProducerMembershipGuard realProducerMembershipGuard(
      @Value("${llm.generator.require-membership:true}") boolean requireMembership) {
    if (!requireMembership) {
      throw new IllegalStateException(
          "llm.generator.jobs.producer=real exige llm.generator.require-membership=true: con el"
              + " control por cohorte apagado cualquier PROFESSOR consumiría modelo en cualquier"
              + " cohorte");
    }
    return new RealProducerMembershipGuard();
  }

  /** Marca de que el productor real arrancó con el control por cohorte activo. */
  record RealProducerMembershipGuard() { }
}
