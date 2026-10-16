package ar.edu.utn.frc.tup.piv.llm.application.service.openanswer;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

/**
 * Marca lo que solo existe con el corrector de preguntas abiertas encendido
 * ({@code llm.open-answer.enabled=true}, apagado por defecto). Apagado, la
 * ruta no existe y responde 404.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
@ConditionalOnProperty(prefix = "llm.open-answer", name = "enabled", havingValue = "true")
public @interface OpenAnswerCorrectionEnabled { }
