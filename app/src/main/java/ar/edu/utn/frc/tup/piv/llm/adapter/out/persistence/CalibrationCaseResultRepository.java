package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import java.math.BigDecimal;
import java.util.UUID;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationCaseResultData;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationCaseResultPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Persiste `calibration_case_results` — hasta esta historia, ningún código
 * escribía ahí (confirmado: `grep calibration_case_results src/main/java` daba
 * 0 resultados). Una fila por caso del golden set evaluado en un run de
 * calibración. */
@Repository
public class CalibrationCaseResultRepository implements CalibrationCaseResultPort {
  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio. */
  public CalibrationCaseResultRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** Persiste el resultado de dominio de un caso de calibración.
   * @param data resultado calculado a persistir */
  @Override
  public void record(CalibrationCaseResultData data) {
    record(
        new CaseResult(
            new CaseIdentity(data.identity().runId(), data.identity().caseId()),
            new Scores(
                data.scores().modelScoresJson(),
                data.scores().humanFinalScore(),
                data.scores().modelFinalScore()),
            new Errors(data.errors().dimensionErrorsJson(), data.errors().finalError())));
  }

  /** Identificadores de una evaluación de caso.
   * @param runId corrida de calibración
   * @param caseId caso evaluado */
  public record CaseIdentity(UUID runId, UUID caseId) { }
  /** Puntajes humano y de modelo de un caso.
   * @param modelScoresJson puntajes del modelo en JSON
   * @param humanFinalScore puntaje humano final
   * @param modelFinalScore puntaje del modelo final */
  public record Scores(String modelScoresJson, BigDecimal humanFinalScore, BigDecimal modelFinalScore) { }
  /** Errores calculados durante la evaluación.
   * @param dimensionErrorsJson errores por dimensión en JSON
   * @param finalError error final */
  public record Errors(String dimensionErrorsJson, BigDecimal finalError) { }
  /** Datos completos a persistir para una evaluación de caso.
   * @param identity identificadores del caso
   * @param scores puntajes calculados
   * @param errors errores calculados */
  public record CaseResult(CaseIdentity identity, Scores scores, Errors errors) { }

  /** Persiste el resultado calculado de un caso de calibración.
   * @param result resultado a persistir */
  public void record(CaseResult result) {
    jdbc.update(
        """
insert into llm.calibration_case_results
  (calibration_run_id, golden_set_case_id, model_scores, human_final_score, model_final_score, dimension_errors, final_error)
values (?, ?, cast(? as jsonb), ?, ?, cast(? as jsonb), ?)
""",
        result.identity().runId(),
        result.identity().caseId(),
        result.scores().modelScoresJson(),
        result.scores().humanFinalScore(),
        result.scores().modelFinalScore(),
        result.errors().dimensionErrorsJson(),
        result.errors().finalError());
  }
}
