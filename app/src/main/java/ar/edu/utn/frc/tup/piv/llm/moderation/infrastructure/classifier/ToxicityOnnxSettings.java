package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier;

import ar.edu.utn.frc.tup.piv.llm.provider.toxicity.ToxicityUrls;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Lectura y validación de la configuración del servicio de toxicidad. Un
 * valor mal escrito no puede tumbar el arranque: la asignación lo lee aunque el
 * servicio esté apagado. La key y la URL se validan para no mandar la key sin
 * cifrar ni con caracteres que rompan la cabecera. */
public final class ToxicityOnnxSettings {
  /** Avisos de configuración; nunca registran la key ni la URL. */
  private static final Logger LOG = LoggerFactory.getLogger(ToxicityOnnxSettings.class);
  /** Cota mínima del piso. */
  private static final double MIN_FLOOR = 0.0;
  /** Cota máxima del piso. */
  private static final double MAX_FLOOR = 1.0;

  private ToxicityOnnxSettings() { }

  /** Sin distinguir mayúsculas; si no se reconoce rige el modo por defecto,
   * con un aviso.
   * @param raw valor configurado, o {@code null}
   * @return el modo */
  public static ToxicityOnnxAdapter.ScoreMode parseScoreMode(String raw) {
    if (raw == null || raw.isBlank()) {
      return ToxicityOnnxAdapter.ScoreMode.CATEGORY_MAX;
    }
    try {
      return ToxicityOnnxAdapter.ScoreMode.valueOf(raw.strip().toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException unknown) {
      LOG.warn("score-mode del servicio de toxicidad no reconocido; rige {}",
          ToxicityOnnxAdapter.ScoreMode.CATEGORY_MAX);
      return ToxicityOnnxAdapter.ScoreMode.CATEGORY_MAX;
    }
  }

  /** Acepta coma decimal; ilegible o fuera de [0, 1] deja el de por defecto,
   * con un aviso.
   * @param raw valor configurado, o {@code null}
   * @return el piso para marcar */
  public static double parseFlagFloor(String raw) {
    if (raw == null || raw.isBlank()) {
      return ToxicityOnnxAdapter.DEFAULT_FLAG_FLOOR;
    }
    double value;
    try {
      value = Double.parseDouble(raw.strip().replace(',', '.'));
    } catch (NumberFormatException unreadable) {
      return invalidFloor();
    }
    boolean inRange = Double.isFinite(value) && value >= MIN_FLOOR && value <= MAX_FLOOR;
    return inRange ? value : invalidFloor();
  }

  private static double invalidFloor() {
    LOG.warn("flag-floor del servicio de toxicidad inválido; rige {}", ToxicityOnnxAdapter.DEFAULT_FLAG_FLOOR);
    return ToxicityOnnxAdapter.DEFAULT_FLAG_FLOOR;
  }

  /** Quita los espacios de los extremos (un salto de línea al copiarla es
   * común) y rechaza caracteres de control, que harían fallar cada request.
   * @param apiKey key configurada
   * @return la key limpia
   * @throws IllegalStateException si falta o no puede ir en una cabecera */
  static String requireHeaderSafeKey(String apiKey) {
    if (apiKey == null || apiKey.isBlank()) {
      throw new IllegalStateException(ToxicityOnnxAdapter.PROVIDER + ": falta apiKey");
    }
    String key = apiKey.strip();
    if (key.chars().anyMatch(Character::isISOControl)) {
      throw new IllegalStateException(
          ToxicityOnnxAdapter.PROVIDER + ": apiKey tiene caracteres que no pueden ir en una cabecera");
    }
    return key;
  }

  /** @param baseUrl URL base configurada
   * @return la URL, sin espacios alrededor
   * @throws IllegalStateException si falta, no es una URL o mandaría la key
   *     sin cifrar */
  static String requireSafeUrl(String baseUrl) {
    if (!isSafeUrl(baseUrl)) {
      throw new IllegalStateException(
          ToxicityOnnxAdapter.PROVIDER + ": baseUrl debe ser HTTPS (HTTP solo hacia localhost)");
    }
    return baseUrl.trim();
  }

  /** La usa también la condición del bean: con una URL insegura no se
   * registra. Misma regla que el proveedor de Back Office, que vive en
   * {@link ToxicityUrls}.
   * @param baseUrl URL base, o {@code null}
   * @return si es HTTPS, o HTTP hacia loopback */
  public static boolean isSafeUrl(String baseUrl) {
    return ToxicityUrls.isSafe(baseUrl);
  }
}
