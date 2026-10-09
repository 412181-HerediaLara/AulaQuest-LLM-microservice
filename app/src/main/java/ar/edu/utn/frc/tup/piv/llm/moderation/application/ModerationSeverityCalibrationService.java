package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityCalibrationCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityCalibrationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityThresholdCalibrator;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityThresholds;
import java.util.List;
import java.util.Map;

/** Calibración de la severidad de moderación (EP-08, H05-05): corre el
 * calibrador sobre el set de calibración y compara lo recomendado con la
 * configuración vigente. No es la calibración del evaluador (cursos y
 * desafíos). Sin Spring: lo arma quien tiene la configuración. */
public final class ModerationSeverityCalibrationService {

  /** Diferencia máxima para considerar iguales dos umbrales. */
  private static final double TOLERANCE = 1e-9;

  /** Clasificador con la configuración vigente (application.yml). */
  private final SeverityClassifier configured;
  /** Calibrador de dominio. */
  private final SeverityThresholdCalibrator calibrator;

  /** @param configuredParam clasificador con la configuración vigente */
  public ModerationSeverityCalibrationService(SeverityClassifier configuredParam) {
    this(configuredParam, new SeverityThresholdCalibrator());
  }

  /** @param configuredParam clasificador con la configuración vigente
   * @param calibratorParam calibrador de dominio */
  public ModerationSeverityCalibrationService(
      SeverityClassifier configuredParam, SeverityThresholdCalibrator calibratorParam) {
    if (configuredParam == null || calibratorParam == null) {
      throw new IllegalArgumentException("configured y calibrator son obligatorios");
    }
    this.configured = configuredParam;
    this.calibrator = calibratorParam;
  }

  /** @param provider id del proveedor
   * @param cases solo casos de calibración (nunca el golden set)
   * @param answers respuestas grabadas del proveedor, por id de caso
   * @return la tabla y lo recomendado para ese proveedor */
  public SeverityCalibrationResult calibrate(
      String provider,
      List<SeverityCalibrationCase> cases,
      Map<String, ClassificationResult> answers) {
    return calibrator.calibrate(provider, cases, answers, configured);
  }

  /** @param result resultado de {@link #calibrate}
   * @return true si la configuración vigente ya es la recomendada */
  public boolean matchesConfiguration(SeverityCalibrationResult result) {
    if (result.byCategory()) {
      return configured.categoriesFor(result.provider())
          .map(current -> current.equals(result.categories()))
          .orElse(false);
    }
    SeverityThresholds current = configured.thresholdsFor(result.provider());
    return Math.abs(current.media() - result.thresholds().media()) < TOLERANCE
        && Math.abs(current.alta() - result.thresholds().alta()) < TOLERANCE;
  }
}
