package ar.edu.utn.frc.tup.piv.llm.configuration;

import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationDriftProperties;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationRateLimitProperties;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationRepetitionProperties;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationTimingProperties;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationVerdictProperties;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.GeneratorCallProperties;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.GoldenSetProposalProperties;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.StagedScoringProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** Registra los umbrales propios del veredicto de calibración
 * (`llm.calibration.verdict`) la cantidad de repeticiones por caso
 * (`llm.calibration.repetitions`) y los tiempos de la corrida
 * (`llm.calibration.call-timeout-ms`, `llm.calibration.time-budget-ms`) y el
 * límite de tasa del proveedor (`llm.calibrations.rate-limit`) y las
 * regeneraciones de la propuesta asistida (`llm.golden-set-proposal`). */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({CalibrationVerdictProperties.class, CalibrationRepetitionProperties.class,
    CalibrationTimingProperties.class, CalibrationRateLimitProperties.class, StagedScoringProperties.class,
    GoldenSetProposalProperties.class, GeneratorCallProperties.class, CalibrationDriftProperties.class})
public class CalibrationVerdictConfiguration {
}
