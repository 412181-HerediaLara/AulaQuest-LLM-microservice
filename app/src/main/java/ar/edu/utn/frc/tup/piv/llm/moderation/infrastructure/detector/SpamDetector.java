package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.detector;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.DetectionResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationReasonCode;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationDetectorPort;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Detector de spam por frecuencia y densidad de hipervínculos (T4): - Evalúa
 * densidad de URLs: clasifica como FAIL con SPAM si hay >= 3 URLs distintas en
 * &lt; 200 caracteres (CA3). - Detecta repetición excesiva de tokens idénticos
 * (token flooding) e inundación de caracteres repetidos (>= 15). - Rendimiento
 * objetivo: latencia &lt; 3 ms en memoria. */
@Component
// EP-08 H03-08: fuera de todo POST /decisions; se borra en H03-09.
@Deprecated(since = "EP-08")
public class SpamDetector implements ModerationDetectorPort {

  /** Logger de la clase. */
  private static final Logger LOG = LoggerFactory.getLogger(SpamDetector.class);
  /** Nombre identificador de este detector. */
  private static final String DETECTOR_NAME = "spam";

  /** Reconoce URLs http(s) o www. dentro del texto. */
  private static final Pattern URL_PATTERN =
      Pattern.compile("(?i)\\b(?:https?://|www\\.)[\\w\\-._~:/?#\\[\\]@!$&'()*+,;=%]+");
  /** Puntuación final a recortar de una URL detectada. */
  private static final Pattern TRAILING_PUNCTUATION = Pattern.compile("[.,!?;:\")\\]]+$");
  /** Detecta 15+ repeticiones consecutivas del mismo carácter no blanco. */
  private static final Pattern CHAR_FLOODING_PATTERN = Pattern.compile("([^\\s])\\1{14,}");

  /** Cantidad de URLs distintas a partir de la cual un texto corto se considera
   * spam. */
  private final int maxDistinctUrlsShortText;
  /** Longitud máxima de texto considerada "corta" a efectos de densidad de URLs. */
  private final int shortTextMaxChars;
  /** Cantidad de repeticiones de un mismo token a partir de la cual se evalúa
   * token flooding. */
  private final int maxTokenRepetition;

  /** Valor por defecto de {@link #maxDistinctUrlsShortText}. */
  private static final int DEFAULT_MAX_DISTINCT_URLS_SHORT_TEXT = 3;
  /** Valor por defecto de {@link #shortTextMaxChars}. */
  private static final int DEFAULT_SHORT_TEXT_MAX_CHARS = 200;
  /** Valor por defecto de {@link #maxTokenRepetition}. */
  private static final int DEFAULT_MAX_TOKEN_REPETITION = 5;
  /** Proporción mínima del total de tokens que debe representar el token
   * dominante. */
  private static final double DOMINANT_TOKEN_SHARE_THRESHOLD = 0.35;
  /** Repeticiones absolutas de un token a partir de las cuales se bloquea sin
   * mirar proporción. */
  private static final int ABSOLUTE_TOKEN_REPETITION_THRESHOLD = 8;
  /** Longitud mínima de un token considerada para la frecuencia. */
  private static final int MINIMUM_TOKEN_LENGTH = 2;

  /** Usa los valores por defecto de densidad de URLs y repetición de tokens. */
  public SpamDetector() {
    this(
        DEFAULT_MAX_DISTINCT_URLS_SHORT_TEXT,
        DEFAULT_SHORT_TEXT_MAX_CHARS,
        DEFAULT_MAX_TOKEN_REPETITION);
  }

  /** @param maxDistinctUrlsShortTextParam URLs distintas que marcan spam
   * @param shortTextMaxCharsParam longitud máxima de texto considerada "corta"
   * @param maxTokenRepetitionParam repeticiones de un token que evalúan flooding */
  @org.springframework.beans.factory.annotation.Autowired
  public SpamDetector(
      @Value("${llm.moderation.spam.max-distinct-urls-short-text:3}") int maxDistinctUrlsShortTextParam,
      @Value("${llm.moderation.spam.short-text-max-chars:200}") int shortTextMaxCharsParam,
      @Value("${llm.moderation.spam.max-token-repetition:5}") int maxTokenRepetitionParam) {
    this.maxDistinctUrlsShortText = maxDistinctUrlsShortTextParam;
    this.shortTextMaxChars = shortTextMaxCharsParam;
    this.maxTokenRepetition = maxTokenRepetitionParam;
  }

  /** No pensado para extensión.
   * @return nombre identificador de este detector */
  @Override
  public String getName() {
    return DETECTOR_NAME;
  }

  /** Evalúa densidad de URLs, inundación de caracteres y repetición anormal de
   * tokens. No pensado para extensión: subclases deben preservar el orden de
   * las tres verificaciones.
   * @param text texto a analizar
   * @param courseId identificador de curso (no usado por este detector)
   * @return resultado inmutable de la evaluación */
  @Override
  public DetectionResult detect(String text, String courseId) {
    long start = System.currentTimeMillis();
    if (text == null || text.isBlank()) {
      return DetectionResult.pass(DETECTOR_NAME, 0);
    }

    DetectionResult verdict = checkUrlDensity(text, start);
    if (verdict == null) {
      verdict = checkCharFlooding(text, start);
    }
    if (verdict == null) {
      verdict = checkTokenFlooding(text, start);
    }
    if (verdict != null) {
      return verdict;
    }

    long latency = Math.max(1, System.currentTimeMillis() - start);
    return DetectionResult.pass(DETECTOR_NAME, latency);
  }

  /**
   * Evalúa la densidad de URLs en el texto.
   *
   * @param text texto a analizar
   * @param start instante de inicio de la detección
   * @return un fallo por densidad de URLs (CA3), o {@code null} si no aplica
   */
  private DetectionResult checkUrlDensity(String text, long start) {
    Matcher urlMatcher = URL_PATTERN.matcher(text);
    Set<String> distinctUrls = new HashSet<>();
    while (urlMatcher.find()) {
      String cleanedUrl =
          TRAILING_PUNCTUATION.matcher(urlMatcher.group()).replaceAll("").toLowerCase(Locale.ROOT);
      distinctUrls.add(cleanedUrl);
    }
    if (distinctUrls.size() < maxDistinctUrlsShortText || text.length() >= shortTextMaxChars) {
      return null;
    }
    long latency = Math.max(1, System.currentTimeMillis() - start);
    LOG.info(
        "Spam detectado por alta densidad de URLs ({} URLs en {} caracteres)",
        distinctUrls.size(),
        text.length());
    return DetectionResult.fail(DETECTOR_NAME, ModerationReasonCode.SPAM, 1.0, latency);
  }

  /**
   * Evalúa la inundación de caracteres repetidos.
   *
   * @param text texto a analizar
   * @param start instante de inicio de la detección
   * @return un fallo por inundación de caracteres (&gt;= 15), o {@code null}
   */
  private DetectionResult checkCharFlooding(String text, long start) {
    if (!CHAR_FLOODING_PATTERN.matcher(text).find()) {
      return null;
    }
    long latency = Math.max(1, System.currentTimeMillis() - start);
    LOG.info("Spam detectado por inundación de caracteres repetidos");
    return DetectionResult.fail(DETECTOR_NAME, ModerationReasonCode.SPAM, 1.0, latency);
  }

  /**
   * Evalúa la repetición anormal de tokens.
   *
   * @param text texto a analizar
   * @param start instante de inicio de la detección
   * @return un fallo por repetición anormal de tokens, o {@code null} si no aplica
   */
  private DetectionResult checkTokenFlooding(String text, long start) {
    String[] tokens = text.toLowerCase(Locale.ROOT).split("\\s+");
    if (tokens.length < maxTokenRepetition) {
      return null;
    }
    Map<String, Integer> freq = new HashMap<>();
    int maxFreq = 0;
    for (String token : tokens) {
      if (token.length() >= MINIMUM_TOKEN_LENGTH) {
        maxFreq = Math.max(maxFreq, freq.merge(token, 1, Integer::sum));
      }
    }

    // Si un token repite >= maxTokenRepetition y representa más del 35%
    // de los tokens totales, o repite >= 8 veces
    boolean isFlooding =
        (maxFreq >= maxTokenRepetition
                && (double) maxFreq / tokens.length >= DOMINANT_TOKEN_SHARE_THRESHOLD)
            || maxFreq >= ABSOLUTE_TOKEN_REPETITION_THRESHOLD;
    if (!isFlooding) {
      return null;
    }
    long latency = Math.max(1, System.currentTimeMillis() - start);
    LOG.info("Spam detectado por repetición anormal de tokens (frecuencia={})", maxFreq);
    return DetectionResult.fail(DETECTOR_NAME, ModerationReasonCode.SPAM, 1.0, latency);
  }
}
