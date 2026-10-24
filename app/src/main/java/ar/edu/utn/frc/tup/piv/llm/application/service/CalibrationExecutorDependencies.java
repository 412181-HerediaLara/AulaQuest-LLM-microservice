package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.CalibrationInferencePolicy;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.Par14Thresholds;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationEvaluatorSkillsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayBudgetPort;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Colaboradores no-port del ejecutor de calibración.
 * @param json serializador de settings y respuestas del evaluador
 * @param policy política de settings de inferencia
 * @param skills skills activas del curso
 * @param budget cuota del gateway para reservar el costo de la corrida
 * @param limits umbrales de PAR-14 con los que aprueba una corrida */
@Component
public record CalibrationExecutorDependencies(
    ObjectMapper json,
    CalibrationInferencePolicy policy,
    CalibrationEvaluatorSkillsPort skills,
    GatewayBudgetPort budget,
    Par14Thresholds limits) {

  /** Constructor que usa Spring. */
  @Autowired
  public CalibrationExecutorDependencies { }

  /** Sin valores publicados por Backoffice: rigen los umbrales de siempre.
   * @param jsonParam serializador de settings y respuestas del evaluador
   * @param policyParam política de settings de inferencia
   * @param skillsParam skills activas del curso
   * @param budgetParam cuota del gateway para reservar el costo */
  public CalibrationExecutorDependencies(ObjectMapper jsonParam,
      CalibrationInferencePolicy policyParam,
      CalibrationEvaluatorSkillsPort skillsParam, GatewayBudgetPort budgetParam) {
    this(jsonParam, policyParam, skillsParam, budgetParam, new Par14Thresholds());
  }
}
