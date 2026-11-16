package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.CalibrationInferencePolicy;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationRepetitionProperties;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationThresholds;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationEvaluatorSkillsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayBudgetPort;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

/** Colaboradores no-port del ejecutor de calibración.
 * @param json serializador de settings y respuestas del evaluador
 * @param policy política de settings de inferencia
 * @param skills skills activas del curso
 * @param budget cuota del gateway para reservar el costo de la corrida
 * @param limits umbrales de calibración (`llm.calibration.verdict`) con los que aprueba una corrida
 * @param repetitions repeticiones por caso (`llm.calibration.repetitions`) */
@Component
public record CalibrationExecutorDependencies(
    ObjectMapper json,
    CalibrationInferencePolicy policy,
    CalibrationEvaluatorSkillsPort skills,
    GatewayBudgetPort budget,
    CalibrationThresholds limits,
    CalibrationRepetitionProperties repetitions) { }
