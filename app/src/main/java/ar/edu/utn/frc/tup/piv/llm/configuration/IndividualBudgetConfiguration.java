package ar.edu.utn.frc.tup.piv.llm.configuration;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** Registra propiedades sin activar cobro ni configuración externa. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(IndividualBudgetSettings.class)
public class IndividualBudgetConfiguration {
  /** Constructor de configuración. */
  public IndividualBudgetConfiguration() { }
}
