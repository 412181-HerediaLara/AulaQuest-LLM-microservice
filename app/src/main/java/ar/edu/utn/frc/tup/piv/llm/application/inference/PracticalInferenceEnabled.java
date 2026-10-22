package ar.edu.utn.frc.tup.piv.llm.application.inference;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

/** La inferencia para Desafíos Prácticos existe solo con
 * {@code llm.inference.practical.enabled=true}. Apagada no hay beans ni rutas:
 * el endpoint responde 404 y el worker no corre. */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
@ConditionalOnProperty(prefix = "llm.inference.practical", name = "enabled", havingValue = "true")
public @interface PracticalInferenceEnabled { }
