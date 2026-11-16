package ar.edu.utn.frc.tup.piv.llm.configuration;

import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationRepetitionProperties;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationVerdictProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** Registra los umbrales propios del veredicto de calibración (`llm.calibration.verdict`)
 * y la cantidad de repeticiones por caso (`llm.calibration.repetitions`). */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({CalibrationVerdictProperties.class, CalibrationRepetitionProperties.class})
public class CalibrationVerdictConfiguration {
}
