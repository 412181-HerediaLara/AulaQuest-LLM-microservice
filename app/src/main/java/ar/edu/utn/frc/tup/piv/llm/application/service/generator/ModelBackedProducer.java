package ar.edu.utn.frc.tup.piv.llm.application.service.generator;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;

/**
 * Marca lo que solo existe cuando el borrador lo arma el generador con
 * modelo: {@code llm.generator.jobs.producer} con valor {@code real} o
 * {@code demo}. {@code @ConditionalOnProperty} no admite dos valores; por eso
 * la condición compartida vive acá. {@code simulated} (por defecto) no la
 * cumple.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.METHOD})
@ConditionalOnExpression(
    "'${llm.generator.jobs.producer:simulated}' == 'real'"
        + " or '${llm.generator.jobs.producer:simulated}' == 'demo'")
public @interface ModelBackedProducer { }
