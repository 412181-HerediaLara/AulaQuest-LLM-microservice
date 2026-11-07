package ar.edu.utn.frc.tup.piv.llm.configuration;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * Habilita la vinculación de propiedades tipadas para la configuración de
 * tiempo de corrida de proveedores LLM ({@link ProviderRuntimeProperties}).
 */
@Configuration
@EnableConfigurationProperties(ProviderRuntimeProperties.class)
public class ProviderRuntimeConfiguration {
}
