package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag.github;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** Habilita la configuración del origen REPOSITORY. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(RepositoryProperties.class)
public class RepositoryConfiguration { }
