package ar.edu.utn.frc.tup.piv.llm.application.service.generator;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

/**
 * Marca lo que solo existe con el pedido y el trabajo de generación
 * encendidos ({@code llm.generator.jobs.enabled=true}, apagado por defecto).
 * Mientras el generador real no esté cableado, un pedido aceptado quedaría
 * pendiente para siempre; por eso sin la propiedad no hay endpoint ni worker.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
@ConditionalOnProperty(
    prefix = "llm.generator.jobs",
    name = "enabled",
    havingValue = "true")
public @interface GenerationJobsEnabled { }
