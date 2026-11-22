package ar.edu.utn.frc.tup.piv.llm.application.model;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Payload de {@code CALIBRATION_DRIFT_DETECTED} v1; solo avisa.
 * @param identity corrida y curso-cohorte
 * @param window correcciones medidas
 * @param score distancia media de la nota final y su umbral
 * @param dimensions distancias por dimensión
 * @param sampleBias sesgo de la muestra */
public record CalibrationDriftDetectedEvent(
    @JsonUnwrapped Identity identity,
    Window window,
    @JsonUnwrapped FinalScore score,
    Dimensions dimensions,
    String sampleBias) {
  /** Aclaración del sesgo de la muestra que viaja en cada aviso. */
  public static final String SAMPLE_BIAS_NOTE =
      "Las correcciones del docente vienen sobre todo de notas dudosas y "
          + "apelaciones, que son los casos difíciles: la distancia puede "
          + "sobreestimar el error del evaluador sobre el total de las notas.";

  /** @param calibrationRunId corrida de calibración
   * @param courseId curso-cohorte dueño de la corrida */
  public record Identity(UUID calibrationRunId, UUID courseId) { }

  /** @param meanFinalDistance distancia media de la nota final
   * @param maxMeanError umbral de la nota final */
  public record FinalScore(BigDecimal meanFinalDistance, BigDecimal maxMeanError) { }

  /** @param sampleCount correcciones medidas
   * @param windowSize tamaño de la ventana móvil */
  public record Window(int sampleCount, int windowSize) { }

  /** @param meanDistances distancia media por dimensión
   * @param exceeded dimensiones cuya media pasa el umbral
   * @param maxMeanDistance umbral por dimensión */
  public record Dimensions(
      Map<String, BigDecimal> meanDistances, List<String> exceeded, BigDecimal maxMeanDistance) { }
}
