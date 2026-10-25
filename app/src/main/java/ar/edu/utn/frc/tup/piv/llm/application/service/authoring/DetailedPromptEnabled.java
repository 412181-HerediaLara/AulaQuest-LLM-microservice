package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

/** El asistente del evaluador del tutor (prompt detallado y golden set
 * asistido) existe solo con {@code llm.evaluation.detailed-prompt.enabled=true}.
 * Apagado no hay beans ni rutas: el endpoint responde 404. */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
@ConditionalOnProperty(prefix = "llm.evaluation.detailed-prompt", name = "enabled", havingValue = "true")
public @interface DetailedPromptEnabled { }
