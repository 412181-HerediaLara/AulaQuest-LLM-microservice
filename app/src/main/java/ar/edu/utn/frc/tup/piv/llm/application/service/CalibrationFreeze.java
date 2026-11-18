package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibratedRubricPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

/** Fija la calibración que rigió una nota como la del desafío (D-11). Una
 * falla no frena la nota: el desafío queda sin congelar y el próximo intento
 * lo vuelve a intentar. */
final class CalibrationFreeze {
  /** Logger de los congelados y sus fallas. */
  private static final Logger LOG = LoggerFactory.getLogger(CalibrationFreeze.class);
  /** Calibración vigente, donde se congela. */
  private final CalibratedRubricPort calibrated;

  private CalibrationFreeze(CalibratedRubricPort calibratedParam) {
    this.calibrated = calibratedParam;
  }

  /** @param calibratedParam calibración vigente
   * @return el congelador sobre ese puerto */
  static CalibrationFreeze of(CalibratedRubricPort calibratedParam) {
    return new CalibrationFreeze(calibratedParam);
  }

  /** @param attempt intento recién calificado
   * @param choice rúbrica y corrida con las que se calificó */
  void onFirstGradedAttempt(
      AttemptEvaluationService.ClosedAttempt attempt, EvaluationRubricChoice.Choice choice) {
    if (attempt.challengeId() == null || !choice.calibrated()) {
      return;
    }
    try {
      if (calibrated.freezeOnFirstGradedAttempt(
          attempt.courseCohortId(), attempt.challengeId(), attempt.attemptId(), choice.runId())) {
        LOG.info("Desafío {} congelado en la corrida {} por el intento {} [curso={}]",
            attempt.challengeId(), choice.runId(), attempt.attemptId(), attempt.courseCohortId());
      }
    } catch (RuntimeException failure) {
      LOG.warn("No se pudo congelar la calibración del desafío {}; la nota se publica igual"
          + " [attempt={}, curso={}, traceparent={}, error={}]", attempt.challengeId(),
          attempt.attemptId(), attempt.courseCohortId(), MDC.get(TraceContext.TRACEPARENT_MDC_KEY),
          failure.getClass().getSimpleName());
      LOG.debug("Detalle del fallo al congelar la calibración del desafío {}", attempt.challengeId(),
          failure);
    }
  }
}
