package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationCaseResultRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseGoldenSetRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RubricVersionRepository;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Arma {@link CalibrationEvaluationRunner.Repositories} a partir de sus
 * repositorios. */
@Configuration
public class CalibrationEvaluationRunnerConfig {

  /** @param runs repositorio de corridas de calibración
   * @param caseResults repositorio de resultados por caso evaluado
   * @param rubrics repositorio de rúbricas
   * @param goldenSets repositorio del golden set
   * @return los repositorios agrupados en {@code Repositories} */
  @Bean
  public CalibrationEvaluationRunner.Repositories calibrationRunRepositories(
      CalibrationRunRepository runs,
      CalibrationCaseResultRepository caseResults,
      RubricVersionRepository rubrics,
      CourseGoldenSetRepository goldenSets) {
    return new CalibrationEvaluationRunner.Repositories(runs, caseResults, rubrics, goldenSets);
  }
}
