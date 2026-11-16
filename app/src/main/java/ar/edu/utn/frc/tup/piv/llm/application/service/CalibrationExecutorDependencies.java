package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.CalibrationInferencePolicy;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationRepetitionProperties;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationThresholds;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationTimingProperties;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationEvaluatorSkillsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayBudgetPort;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Colaboradores no-port del ejecutor de calibración.
 * @param json serializador de settings y respuestas del evaluador
 * @param policy política de settings de inferencia
 * @param skills skills activas del curso
 * @param budget cuota del gateway para reservar el costo de la corrida
 * @param limits umbrales de calibración (`llm.calibration.verdict`) con los que
 *     aprueba una corrida
 * @param repetitions repeticiones por caso (`llm.calibration.repetitions`)
 * @param timing timeout por llamada y tope de tiempo de la corrida
 *     (`llm.calibration`)
 * @param clock reloj que mide el tope de tiempo de la corrida; en los tests,
 *     uno controlable */
@Component
public record CalibrationExecutorDependencies(
    ObjectMapper json,
    CalibrationInferencePolicy policy,
    CalibrationEvaluatorSkillsPort skills,
    GatewayBudgetPort budget,
    CalibrationThresholds limits,
    CalibrationRepetitionProperties repetitions,
    CalibrationTimingProperties timing,
    Clock clock) {

  /** Constructor de Spring: exige todos los colaboradores. */
  @Autowired
  public CalibrationExecutorDependencies {
    Objects.requireNonNull(timing, "timing es obligatorio");
    Objects.requireNonNull(clock, "clock es obligatorio");
  }

  /** Armado sin tiempos ni reloj explícitos: usa los defaults de
   * `llm.calibration` y el reloj del sistema. */
  public CalibrationExecutorDependencies(
      ObjectMapper jsonParam,
      CalibrationInferencePolicy policyParam,
      CalibrationEvaluatorSkillsPort skillsParam,
      GatewayBudgetPort budgetParam,
      CalibrationThresholds limitsParam,
      CalibrationRepetitionProperties repetitionsParam) {
    this(jsonParam, policyParam, skillsParam, budgetParam, limitsParam, repetitionsParam,
        CalibrationTimingProperties.defaults(), Clock.systemUTC());
  }
}
