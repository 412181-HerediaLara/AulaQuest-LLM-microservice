package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.detector;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.DetectionResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationReasonCode;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationDetectorPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.TextNormalizerPort;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.ahocorasick.trie.PayloadEmit;
import org.ahocorasick.trie.PayloadTrie;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Detector determinista de términos ofensivos (T2): - Utiliza el autómata
 * Aho-Corasick en memoria (org.ahocorasick:ahocorasick) con .onlyWholeWords().
 * - Carga diccionarios calibrados con pesos
 * (com.modernmt.text:profanity-filter) para 'es' y 'en'. - Normaliza el texto
 * previamente con TextNormalizerPort para desbaratar evasiones (leet, tildes,
 * etc.). - Evalúa umbrales configurables por curso o por defecto. - Evita. */
@Component
// EP-08 H03-08: fuera de todo POST /decisions; se borra en H03-09.
@Deprecated(since = "EP-08")
public class ProfanityDetector implements ModerationDetectorPort {

  /** Logger de la clase. */
  private static final Logger LOG = LoggerFactory.getLogger(ProfanityDetector.class);
  /** Nombre identificador de este detector. */
  private static final String DETECTOR_NAME = "offensive";
  /** Umbral de score por defecto a partir del cual un término se considera
   * ofensivo. */
  private static final double DEFAULT_THRESHOLD = 0.70;
  /** Cantidad mínima de columnas esperadas en el diccionario tabulado. */
  private static final int DICTIONARY_COLUMNS = 2;

  /** Normalizador de texto usado para neutralizar leet speak, diacríticos y
   * separadores. */
  private final TextNormalizerPort normalizer;
  /** Umbral de score por defecto para cursos sin umbral propio configurado. */
  private final double defaultThreshold;
  /** Umbrales de score configurados por curso, sobre el umbral por defecto. */
  private final Map<String, Double> courseThresholds = new ConcurrentHashMap<>();
  /** Autómata Aho-Corasick en memoria con los términos y sus scores de
   * ofensividad. */
  private final PayloadTrie<Double> trie;

  /** @param normalizerParam normalizador de texto para neutralizar evasiones */
  public ProfanityDetector(TextNormalizerPort normalizerParam) {
    this(normalizerParam, DEFAULT_THRESHOLD, Map.of(), Map.of());
  }

  /** @param normalizerParam normalizador de texto para neutralizar evasiones
   * @param defaultThresholdParam umbral de score por defecto a partir */
  @org.springframework.beans.factory.annotation.Autowired
  public ProfanityDetector(
      TextNormalizerPort normalizerParam,
      @Value("${llm.moderation.offensive.default-threshold:0.70}") double defaultThresholdParam) {
    this(normalizerParam, defaultThresholdParam, Map.of(), Map.of());
  }

  /** @param normalizerParam normalizador de texto para neutralizar evasiones
   * @param defaultThresholdParam umbral de score por defecto para bloquear
   * @param initialCourseThresholds umbrales de score iniciales por curso
   * @param customDictionary términos adicionales (con su score) a sumar */
  public ProfanityDetector(
      TextNormalizerPort normalizerParam,
      double defaultThresholdParam,
      Map<String, Double> initialCourseThresholds,
      Map<String, Double> customDictionary) {
    this.normalizer = normalizerParam;
    this.defaultThreshold = defaultThresholdParam;
    if (initialCourseThresholds != null) {
      this.courseThresholds.putAll(initialCourseThresholds);
    }
    this.trie = buildTrie(normalizerParam, customDictionary);
  }

  /** Configura (o reemplaza) el umbral de score de un curso específico. No
   * pensado para extensión.
   * @param courseId id de curso/cohorte al que aplicar el umbral
   * @param threshold umbral de score a partir del cual bloquear ese curso */
  public void setCourseThreshold(String courseId, double threshold) {
    if (courseId != null && !courseId.isBlank()) {
      this.courseThresholds.put(courseId, threshold);
    }
  }

  /** No pensado para extensión.
   * @return nombre identificador de este detector */
  @Override
  public String getName() {
    return DETECTOR_NAME;
  }

  /** Normaliza el texto y lo evalúa contra el autómata Aho-Corasick de términos
   * ofensivos. No pensado para extensión: subclases deben preservar la
   * normalización previa a la búsqueda.
   * @param text texto a analizar
   * @param courseId identificador de curso, usado para resolver el umbral
   * @return resultado inmutable de la evaluación */
  @Override
  public DetectionResult detect(String text, String courseId) {
    long start = System.currentTimeMillis();
    if (text == null || text.isBlank()) {
      return DetectionResult.pass(DETECTOR_NAME, 0);
    }

    double threshold =
        (courseId != null && courseThresholds.containsKey(courseId))
            ? courseThresholds.get(courseId)
            : defaultThreshold;

    // 1. Normalización para neutralizar leet speak, diacríticos y separadores
    String normalized = normalizer.normalize(text);

    // 2. Búsqueda determinista multilínea en una sola pasada vía Aho-Corasick
    Collection<PayloadEmit<Double>> emits = trie.parseText(normalized);

    double maxScore = 0.0;
    boolean offensiveFound = false;

    for (PayloadEmit<Double> emit : emits) {
      Double score = emit.getPayload();
      if (score != null) {
        if (score > maxScore) {
          maxScore = score;
        }
        if (score >= threshold) {
          offensiveFound = true;
        }
      }
    }

    long latency = Math.max(1, System.currentTimeMillis() - start);

    if (offensiveFound) {
      // Se reporta FAIL sin filtrar la palabra clave ni el patrón interno
      // (CA5 / CA_negativo_1)
      return DetectionResult.fail(DETECTOR_NAME, ModerationReasonCode.OFFENSIVE, maxScore, latency);
    }

    return DetectionResult.pass(DETECTOR_NAME, latency);
  }

  /**
   * Construye el autómata con los diccionarios de clase y las extensiones del curso.
   *
   * @param normalizer normalizador de términos
   * @param customDictionary términos adicionales y sus puntajes
   * @return el autómata listo para consultar
   */
  private static PayloadTrie<Double> buildTrie(
      TextNormalizerPort normalizer, Map<String, Double> customDictionary) {
    PayloadTrie.PayloadTrieBuilder<Double> builder =
        PayloadTrie.<Double>builder().onlyWholeWords().ignoreCase();

    Map<String, Double> terms = new HashMap<>();

    // Cargar diccionario en español de modernmt
    loadClasspathDictionary("com/modernmt/text/profanity/dictionary.es", terms, normalizer);
    // Cargar diccionario en inglés de modernmt
    loadClasspathDictionary("com/modernmt/text/profanity/dictionary.en", terms, normalizer);

    // Incorporar diccionario custom si existe
    if (customDictionary != null) {
      for (Map.Entry<String, Double> entry : customDictionary.entrySet()) {
        String normKey = normalizer.normalize(entry.getKey());
        if (!normKey.isBlank()) {
          terms.put(normKey, entry.getValue());
        }
      }
    }

    // Agregar términos al trie
    for (Map.Entry<String, Double> entry : terms.entrySet()) {
      builder.addKeyword(entry.getKey(), entry.getValue());
    }

    LOG.info(
        "Autómata Aho-Corasick de ofensividad inicializado con {} términos en memoria.",
        terms.size());
    return builder.build();
  }

  /**
   * Carga un diccionario desde el classpath en el mapa de términos.
   *
   * @param resourcePath ruta del recurso a cargar
   * @param target mapa destino de términos y puntajes
   * @param normalizer normalizador de términos
   */
  private static void loadClasspathDictionary(
      String resourcePath, Map<String, Double> target, TextNormalizerPort normalizer) {
    try (InputStream is = ProfanityDetector.class.getResourceAsStream('/' + resourcePath)) {
      if (is == null) {
        LOG.warn("Recurso de diccionario de profanidad no encontrado: {}", resourcePath);
        return;
      }
      try (BufferedReader reader =
          new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
        String line = reader.readLine();
        while (line != null) {
          processDictionaryLine(line, target, normalizer);
          line = reader.readLine();
        }
      }
    } catch (Exception e) {
      LOG.error("Error cargando diccionario de profanidad desde {}", resourcePath, e);
    }
  }

  /** Parsea una línea {@code término\tscore}, o la ignora si es inválida.
   * @param rawLine línea de diccionario sin procesar
   * @param target mapa destino de términos y puntajes
   * @param normalizer normalizador de términos */
  private static void processDictionaryLine(
      String rawLine, Map<String, Double> target, TextNormalizerPort normalizer) {
    String line = rawLine.trim();
    if (line.isEmpty() || line.startsWith("#")) {
      return;
    }
    String[] parts = line.split("\\t");
    if (parts.length < DICTIONARY_COLUMNS) {
      return;
    }
    String term = normalizer.normalize(parts[0].trim());
    if (term.isBlank()) {
      return;
    }
    try {
      target.merge(term, Double.parseDouble(parts[1].trim()), Math::max);
    } catch (NumberFormatException ignored) {
      // Ignorar línea con formato numérico inválido
    }
  }
}
