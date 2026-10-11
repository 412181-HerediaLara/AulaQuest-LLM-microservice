package ar.edu.utn.frc.tup.piv.llm.configuration;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.JdbcGeneratorMaterialAdapter;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GeneratorMaterialPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.generator.GenerationJobsEnabled;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Material real del generador: documentos y fragmentos que el RAG ya indexó.
 * Se elige a propósito con {@code llm.generator.material.source=rag}, así no
 * compite con el material en memoria de la demo ni cambia lo que hay hoy.
 */
@Configuration
@GenerationJobsEnabled
public class GeneratorRagMaterialConfiguration {

  /**
   * Lectura del material desde las tablas del RAG, sin escribir en ellas.
   *
   * @param jdbc acceso JDBC
   * @return puerto de lectura del material del curso
   */
  @Bean
  @ConditionalOnProperty(
      prefix = "llm.generator.material",
      name = "source",
      havingValue = "rag")
  GeneratorMaterialPort generatorRagMaterial(JdbcTemplate jdbc) {
    return new JdbcGeneratorMaterialAdapter(jdbc);
  }
}
