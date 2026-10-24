package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag.github;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositoryLimits;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Habilita la configuración del origen REPOSITORY. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(RepositoryProperties.class)
public class RepositoryConfiguration {

  /** @param properties configuración del origen
   * @return los límites que aplica el worker al extraer un repositorio */
  @Bean
  public RepositoryLimits repositoryLimits(RepositoryProperties properties) {
    return properties.limits();
  }
}
