package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Parámetros del servicio de toxicidad que no dependen de la credencial: un
 * solo lugar para sus valores por defecto, compartido por el bean registrado
 * por configuración y por la asignación de Back Office. Existe aunque el
 * servicio esté apagado, por eso lee el modo y el piso como texto: un valor mal
 * escrito no puede impedir que arranque la moderación. */
@Component
public class ToxicityOnnxConfig {

  /** Techo HTTP por defecto, en ms. */
  private static final int DEFAULT_TIMEOUT_MS = 5000;

  /** Techo HTTP de cada llamada, en ms. */
  private final int timeoutMs;
  /** Cómo se forma el score. */
  private final ToxicityOnnxAdapter.ScoreMode scoreMode;
  /** Score mínimo para marcar. */
  private final double flagFloor;
  /** Se invoca en cada 401 del servicio. */
  private final Runnable onUnauthorized;

  /** @param timeoutMsParam techo HTTP, en ms
   * @param scoreModeParam modo configurado, tal como vino
   * @param flagFloorParam piso configurado, tal como vino
   * @param registry registro de métricas, o {@code null} */
  @Autowired
  public ToxicityOnnxConfig(
      @Value("${llm.moderation.classifiers.onnx-toxicity.timeout-ms:5000}") int timeoutMsParam,
      @Value("${llm.moderation.classifiers.onnx-toxicity.score-mode:CATEGORY_MAX}") String scoreModeParam,
      @Value("${llm.moderation.classifiers.onnx-toxicity.flag-floor:0.10}") String flagFloorParam,
      @Autowired(required = false) MeterRegistry registry) {
    this(timeoutMsParam, ToxicityOnnxSettings.parseScoreMode(scoreModeParam),
        ToxicityOnnxSettings.parseFlagFloor(flagFloorParam), ToxicityOnnxAdapter.unauthorizedCounter(registry));
  }

  /** @param timeoutMsParam techo HTTP, en ms
   * @param scoreModeParam modo ya leído
   * @param flagFloorParam piso ya leído
   * @param onUnauthorizedParam se invoca en cada 401 (null: nada) */
  public ToxicityOnnxConfig(
      int timeoutMsParam,
      ToxicityOnnxAdapter.ScoreMode scoreModeParam,
      double flagFloorParam,
      Runnable onUnauthorizedParam) {
    this.timeoutMs = timeoutMsParam;
    this.scoreMode = scoreModeParam;
    this.flagFloor = flagFloorParam;
    this.onUnauthorized = onUnauthorizedParam;
  }

  /** @return los valores por defecto, sin métrica */
  public static ToxicityOnnxConfig defaults() {
    return new ToxicityOnnxConfig(
        DEFAULT_TIMEOUT_MS, ToxicityOnnxAdapter.ScoreMode.CATEGORY_MAX, ToxicityOnnxAdapter.DEFAULT_FLAG_FLOOR, null);
  }

  /** No pensado para extensión.
   * @return techo HTTP de cada llamada, en ms */
  public int getTimeoutMs() {
    return timeoutMs;
  }

  /** No pensado para extensión.
   * @return cómo se forma el score */
  public ToxicityOnnxAdapter.ScoreMode getScoreMode() {
    return scoreMode;
  }

  /** No pensado para extensión.
   * @return score mínimo para marcar */
  public double getFlagFloor() {
    return flagFloor;
  }

  /** No pensado para extensión.
   * @return lo que se invoca en cada 401, o {@code null} */
  public Runnable getOnUnauthorized() {
    return onUnauthorized;
  }
}
