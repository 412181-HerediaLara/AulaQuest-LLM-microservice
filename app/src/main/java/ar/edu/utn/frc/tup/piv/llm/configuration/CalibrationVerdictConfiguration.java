package ar.edu.utn.frc.tup.piv.llm.configuration;

import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationDriftProperties;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationEffectProperties;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationRateLimitProperties;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationRepetitionProperties;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationTimingProperties;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationVerdictProperties;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.GeneratorCallProperties;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.GoldenSetProposalProperties;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.StagedScoringProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** Registra los umbrales del veredicto (`llm.calibration.verdict`), las
 * repeticiones por caso (`llm.calibration.repetitions`), los tiempos de la
 * corrida (`llm.calibration.call-timeout-ms`, `time-budget-ms`), el límite
 * de tasa (`llm.calibrations.rate-limit`), las regeneraciones de la propuesta
 * asistida (`llm.golden-set-proposal`) y el efecto del paquete
 * (`llm.calibration.effect`). */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({CalibrationVerdictProperties.class, CalibrationRepetitionProperties.class,
    CalibrationTimingProperties.class, CalibrationRateLimitProperties.class, StagedScoringProperties.class,
    GoldenSetProposalProperties.class, GeneratorCallProperties.class, CalibrationDriftProperties.class,
    CalibrationEffectProperties.class})
public class CalibrationVerdictConfiguration {
}
