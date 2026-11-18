package ar.edu.utn.frc.tup.piv.llm.configuration;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.JdbcGeneratorMaterialAdapter;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.SectionAvailabilityFilter;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GeneratorMaterialPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.TutorSectionAvailability;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.PublicMaterialService;
import ar.edu.utn.frc.tup.piv.llm.application.service.generator.GenerationJobsEnabled;
import ar.edu.utn.frc.tup.piv.llm.application.service.generator.SectionAvailabilityGeneratorMaterial;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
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
   * @param jdbc acceso JDBC
   * @param windows corte por ventana de disponibilidad que llega por eventos
   * @param availability disponibilidad de las secciones en Cursos
   * @param sectionAvailability si se excluye material de secciones cerradas
   * @return puerto de lectura del material del curso
   */
  @Bean
  @ConditionalOnProperty(
      prefix = "llm.generator.material",
      name = "source",
      havingValue = "rag")
  GeneratorMaterialPort generatorRagMaterial(
      JdbcTemplate jdbc,
      SectionAvailabilityFilter windows,
      ObjectProvider<PublicMaterialService> availability,
      @Value("${" + TutorSectionAvailability.PROPERTY + ":false}") boolean sectionAvailability) {
    GeneratorMaterialPort material = new JdbcGeneratorMaterialAdapter(jdbc, windows);
    return sectionAvailability
        ? new SectionAvailabilityGeneratorMaterial(material, availability.getObject())
        : material;
  }
}
