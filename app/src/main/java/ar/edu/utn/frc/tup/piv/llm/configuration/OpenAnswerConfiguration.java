package ar.edu.utn.frc.tup.piv.llm.configuration;

import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.OpenAnswerAiProperties;
import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.OpenAnswerCoverageProperties;
import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.OpenAnswerKeyTermsProperties;
import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.OpenAnswerLanguageProperties;
import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.OpenAnswerMaterialProperties;
import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.OpenAnswerProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** Configuración del corrector de preguntas abiertas (LLM-EP12-H01 y H02). */
@Configuration
@EnableConfigurationProperties({OpenAnswerProperties.class, OpenAnswerAiProperties.class,
    OpenAnswerMaterialProperties.class, OpenAnswerKeyTermsProperties.class,
    OpenAnswerLanguageProperties.class, OpenAnswerCoverageProperties.class})
public class OpenAnswerConfiguration { }
