package ar.edu.utn.frc.tup.piv.llm.configuration;

import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.OpenAnswerProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** Registra la configuración del corrector de preguntas abiertas (LLM-EP12-H01). */
@Configuration
@EnableConfigurationProperties(OpenAnswerProperties.class)
public class OpenAnswerConfiguration { }
