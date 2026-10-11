package ar.edu.utn.frc.tup.piv.llm.configuration;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.generator.GatewayQuestionModel;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GeneratorMaterialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.generator.FragmentSelectionService;
import ar.edu.utn.frc.tup.piv.llm.application.service.generator.GenerationJobProperties;
import ar.edu.utn.frc.tup.piv.llm.application.service.generator.GenerationJobsEnabled;
import ar.edu.utn.frc.tup.piv.llm.application.service.generator.GeneratorProperties;
import ar.edu.utn.frc.tup.piv.llm.application.service.generator.QuestionGenerationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.generator.QuestionJsonReader;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.DailyQuota;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationRequestValidator;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.RetryPolicy;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.security.SecureRandom;
import java.util.random.RandomGenerator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Piezas del pedido de generación que viven en el dominio y no son beans por
 * sí mismas. Solo existen con el trabajo de generación encendido.
 */
@Configuration
@GenerationJobsEnabled
public class GenerationJobConfiguration {

  /** Prefijo de las propiedades del trabajo de generación. */
  private static final String JOBS_PREFIX = "llm.generator.jobs";
  /** Propiedad que elige el productor de contenido. */
  private static final String PRODUCER_PROPERTY = "producer";
  /** Valor del productor real. */
  private static final String PRODUCER_REAL = "real";

  /**
   * Validador del pedido con los límites configurados.
   *
   * @param properties límites del generador
   * @return validador del pedido
   */
  @Bean
  GenerationRequestValidator generationRequestValidator(GeneratorProperties properties) {
    return new GenerationRequestValidator(properties.limits());
  }

  /**
   * Política de reintentos del trabajo.
   *
   * @param properties configuración del trabajo
   * @return política validada
   */
  @Bean
  RetryPolicy generationRetryPolicy(GenerationJobProperties properties) {
    return properties.retryPolicy();
  }

  /**
   * Cupo diario de pedidos por docente y curso-cohorte.
   *
   * @param properties configuración del trabajo
   * @return cupo validado
   */
  @Bean
  DailyQuota generationDailyQuota(GenerationJobProperties properties) {
    return properties.dailyQuota();
  }

  /**
   * Fuente de las semillas del sorteo de fragmentos.
   *
   * @return generador de números aleatorios
   */
  @Bean
  RandomGenerator generationSeeds() {
    return new SecureRandom();
  }

  /**
   * Impide arrancar con el productor real y el control por cohorte apagado.
   * Cualquier PROFESSOR consumiría modelo sobre cualquier cohorte.
   *
   * @param requireMembership valor de {@code llm.generator.require-membership}
   * @return marca de que el control se verificó al arrancar
   */
  @Bean
  @ConditionalOnProperty(prefix = JOBS_PREFIX, name = PRODUCER_PROPERTY, havingValue = PRODUCER_REAL)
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

  /** @param configs modelo asignado por función
   * @param deployments despliegues de modelo
   * @param adapter puerto runtime del proveedor
   * @param executor decorador común del AI Gateway
   * @return modelo del generador por el AI Gateway, solo con el productor real */
  @Bean
  @ConditionalOnProperty(prefix = JOBS_PREFIX, name = PRODUCER_PROPERTY, havingValue = PRODUCER_REAL)
  GatewayQuestionModel gatewayQuestionModel(
      FunctionModelConfigRepository configs,
      ModelDeploymentRepository deployments,
      ModelInvocationPort adapter,
      GatewayExecutor executor) {
    return new GatewayQuestionModel(configs, deployments, adapter, executor);
  }

  /** @param mapper lector JSON
   * @param properties límites configurados del generador
   * @return lector del JSON de las preguntas; también valida la edición manual */
  @Bean
  QuestionJsonReader questionJsonReader(ObjectMapper mapper, GeneratorProperties properties) {
    return new QuestionJsonReader(mapper, properties.limits());
  }

  /** @param material puerto de lectura del material
   * @param validator validador del pedido
   * @return selección de un fragmento por lugar, solo con el productor real */
  @Bean
  @ConditionalOnProperty(prefix = JOBS_PREFIX, name = PRODUCER_PROPERTY, havingValue = PRODUCER_REAL)
  FragmentSelectionService fragmentSelectionService(
      GeneratorMaterialPort material, GenerationRequestValidator validator) {
    return new FragmentSelectionService(material, validator);
  }

  /** @param selection elección de fragmentos
   * @param model puerto del modelo de la función generador
   * @param reader lector del JSON de cada pregunta
   * @param validator validador del pedido
   * @return generación de las preguntas del borrador, solo con el productor real */
  @Bean
  @ConditionalOnProperty(prefix = JOBS_PREFIX, name = PRODUCER_PROPERTY, havingValue = PRODUCER_REAL)
  QuestionGenerationService questionGenerationService(
      FragmentSelectionService selection,
      GatewayQuestionModel model,
      QuestionJsonReader reader,
      GenerationRequestValidator validator) {
    return new QuestionGenerationService(selection, model, reader, validator);
  }
}
