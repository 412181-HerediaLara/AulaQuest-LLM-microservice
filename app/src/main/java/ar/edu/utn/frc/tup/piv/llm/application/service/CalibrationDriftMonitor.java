package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationDriftDetectedEvent;
import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationCorrection;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationDriftProperties;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationVerdictProperties;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDriftPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDriftPort.DriftState;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDriftPort.Observation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDriftPort.RunContext;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDrift;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Vigila si el evaluador se aleja de lo que corrige el docente (V3).
 * Con el mínimo de muestras de la corrida, si la media de la nota final o
 * de una dimensión pasa su umbral, emite CALIBRATION_DRIFT_DETECTED: una
 * vez, y otra solo si antes bajó. No suspende. La muestra está sesgada
 * a los casos difíciles; el aviso lo declara. */
@Service
public class CalibrationDriftMonitor {
  /** Tipo de evento que se emite al detectar deriva. */
  public static final String CALIBRATION_DRIFT_DETECTED = "CALIBRATION_DRIFT_DETECTED";

  /** Outbox transaccional de eventos. */
  private final KafkaEventProducer events;
  /** Persistencia de la deriva. */
  private final CalibrationDriftPort drift;
  /** Parámetros de la ventana y del umbral por dimensión. */
  private final CalibrationDriftProperties properties;
  /** Umbral de la nota final: el del veredicto. */
  private final CalibrationVerdictProperties verdict;

  /** @param eventsParam outbox transaccional de eventos
   * @param driftParam persistencia de la deriva
   * @param propertiesParam ventana, mínimo y umbral por dimensión
   * @param verdictParam umbrales del veredicto, de donde sale max-mean-error */
  public CalibrationDriftMonitor(KafkaEventProducer eventsParam, CalibrationDriftPort driftParam,
      CalibrationDriftProperties propertiesParam, CalibrationVerdictProperties verdictParam) {
    this.events = eventsParam;
    this.drift = driftParam;
    this.properties = propertiesParam;
    this.verdict = verdictParam;
  }

  /** Mide la corrida de la evaluación corregida y avisa si corresponde.
   * Corre en su propia transacción, con el estado de la corrida bajo candado.
   * @param correction corrección recién guardada */
  @Transactional(propagation = Propagation.REQUIRES_NEW)
  public void onCorrection(EvaluationCorrection correction) {
    if (!properties.enabled()) {
      return;
    }
    Optional<RunContext> found = drift.runOf(correction.target().evaluationId());
    if (found.isEmpty()) {
      return;
    }
    RunContext run = found.get();
    DriftState state = drift.lockState(run);
    CalibrationDrift.Thresholds thresholds = properties.thresholds(verdict.maxMeanError());
    List<Observation> recent = drift.recent(run.runId(), run.courseId(), thresholds.windowSize());
    CalibrationDrift.Assessment assessment =
        CalibrationDrift.assess(recent.stream().map(CalibrationDriftMonitor::sampleOf).toList(), thresholds);
    if (assessment.drifting() && !state.alerted()) {
      emit(run, assessment, thresholds);
      drift.save(run.runId(), new DriftState(true, state.emissions() + 1), assessment.sampleCount());
    } else if (!assessment.drifting() && state.alerted()) {
      drift.save(run.runId(), new DriftState(false, state.emissions()), assessment.sampleCount());
    }
  }

  private void emit(RunContext run, CalibrationDrift.Assessment assessment,
      CalibrationDrift.Thresholds thresholds) {
    events.enqueueForCourse(
        KafkaTopics.LLM_EVENTS,
        run.courseId().toString(),
        CALIBRATION_DRIFT_DETECTED,
        new CalibrationDriftDetectedEvent(
            new CalibrationDriftDetectedEvent.Identity(run.runId(), run.courseId()),
            new CalibrationDriftDetectedEvent.Window(assessment.sampleCount(), thresholds.windowSize()),
            new CalibrationDriftDetectedEvent.FinalScore(
                assessment.meanFinalDistance(), thresholds.maxMeanError()),
            new CalibrationDriftDetectedEvent.Dimensions(
                assessment.meanDimensionDistances(),
                assessment.exceededDimensions(),
                thresholds.maxDimensionMeanError()),
            CalibrationDriftDetectedEvent.SAMPLE_BIAS_NOTE),
        run.courseId());
  }

  private static CalibrationDrift.Sample sampleOf(Observation observation) {
    if (observation.upheld()) {
      return CalibrationDrift.Sample.upheld(observation.aiDimensions().keySet());
    }
    return CalibrationDrift.Sample.corrected(
        observation.aiFinal(), observation.aiDimensions(), observation.teacherFinal(),
        observation.teacherDimensions());
  }
}
