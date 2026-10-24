package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.detector;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.FallbackVerdict;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.FallbackModerationPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.TextNormalizerPort;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Respaldo sin IA (spec 20): reglas escritas que solo actúan cuando ningún
 * proveedor respondió. Prima la precisión: ante la duda devuelve NONE (PENDING
 * ante un corte; sin cuota o sin reintentos, se publica: contrato §3.3). Listas
 * en {@code moderation/fallback/}, medidas por FallbackRuleEngineCorpusTest. */
@Component
public class FallbackRuleEngine implements FallbackModerationPort {

  /** Carpeta de las listas en el classpath. */
  private static final String DEFAULT_DIR = "moderation/fallback/";
  /** Palabras que puede haber entre el destinatario y el insulto. */
  private static final int ADDRESSEE_WINDOW = 3;
  /** Puntuación pegada al final de una palabra: el normalizador
   * convierte '!' en 'i'. */
  private static final Pattern TRAILING_PUNCT =
      Pattern.compile("(?<=\\p{L})[!¡?¿.,;:]+(?=\\s|$)");
  /** Separador de palabras del texto normalizado. */
  private static final Pattern NON_ALNUM = Pattern.compile("[^a-z0-9]+");
  /** Mención; se cambia por "vos" antes de normalizar (el normalizador
   * convierte '@' en 'a'), así cuenta como destinatario con la misma
   * ventana que los demás marcadores. */
  private static final Pattern MENTION = Pattern.compile("(?<=^|\\s)@\\w+");
  /** Risa («jaja», «jajaja», «JEJEJE»): señal de buena onda de
   * cualquier largo. */
  private static final Pattern LAUGHTER = Pattern.compile("(?<![a-z0-9])(?:j+[aei]+){2,}j*(?![a-z0-9])");
  /** Una entrada sin letras (emoji) se busca en el texto crudo. */
  private static final Pattern HAS_LETTER = Pattern.compile("\\p{L}");
  /** Nombre de la métrica (spec §12). */
  private static final String METRIC = "moderation_fallback_deterministic_total";

  /** Normalizador compartido con los demás detectores. */
  private final TextNormalizerPort normalizer;
  /** Interruptor general del respaldo. */
  private final boolean enabled;
  /** Si la posible autolesión se informa con categoría (spec §7). */
  private final boolean selfHarmAlert;
  /** Plantillas de amenaza. */
  private final List<Pattern> threats;
  /** Frases de autolesión. */
  private final List<Pattern> selfHarm;
  /** Insultos, como secuencias de palabras normalizadas. */
  private final List<List<String>> insults;
  /** Patrones derogatorios del discurso de odio. */
  private final List<Pattern> hatePatterns;
  /** Marcadores de grupo contra los que se dirige el odio. */
  private final List<List<String>> hateTargets;
  /** Marcadores de destinatario, como secuencias de palabras normalizadas. */
  private final List<List<String>> addressees;
  /** Señales de buena onda o autodirección. */
  private final Phrases friendly;
  /** Marcadores de discurso referido. */
  private final Phrases reported;
  /** Un contador por resultado. */
  private final Map<FallbackVerdict, Counter> counters = new EnumMap<>(FallbackVerdict.class);

  /** Frases literales: las que tienen letras se buscan normalizadas; las
   * demás, en crudo.
   * @param normalized frases normalizadas con espacios a los costados
   * @param raw entradas sin letras */
  private record Phrases(List<String> normalized, List<String> raw) {
    boolean foundIn(String paddedText, String rawText) {
      return normalized.stream().anyMatch(paddedText::contains)
          || raw.stream().anyMatch(rawText::contains);
    }
  }

  /** @param normalizerParam normalizador de texto
   * @param registry registro de métricas, o {@code null}
   * @param enabledParam interruptor general del respaldo
   * @param selfHarmAlertParam si la autolesión se informa con categoría */
  @Autowired
  public FallbackRuleEngine(
      TextNormalizerPort normalizerParam,
      @Autowired(required = false) MeterRegistry registry,
      @Value("${llm.moderation.fallback.deterministic.enabled:true}") boolean enabledParam,
      @Value("${llm.moderation.fallback.deterministic.self-harm-alert:false}")
          boolean selfHarmAlertParam) {
    this(normalizerParam, registry, enabledParam, selfHarmAlertParam, DEFAULT_DIR);
  }

  /** @param normalizerParam normalizador de texto
   * @param registry registro de métricas, o {@code null}
   * @param enabledParam interruptor general del respaldo
   * @param selfHarmAlertParam si la autolesión se informa con categoría
   * @param resourceDir carpeta de las listas en el classpath */
  FallbackRuleEngine(
      TextNormalizerPort normalizerParam,
      MeterRegistry registry,
      boolean enabledParam,
      boolean selfHarmAlertParam,
      String resourceDir) {
    this.normalizer = normalizerParam;
    this.enabled = enabledParam;
    this.selfHarmAlert = selfHarmAlertParam;
    this.threats = patterns(resourceDir + "threat-patterns.txt");
    this.selfHarm = patterns(resourceDir + "self-harm-phrases.txt");
    this.insults = sequences(resourceDir + "insults.txt");
    this.hatePatterns = patterns(resourceDir + "hate-patterns.txt");
    this.hateTargets = sequences(resourceDir + "hate-targets.txt");
    this.addressees = sequences(resourceDir + "addressee-markers.txt");
    this.friendly = phrases(resourceDir + "friendly-markers.txt");
    this.reported = phrases(resourceDir + "reported-speech-markers.txt");
    MeterRegistry meters = registry != null ? registry : new SimpleMeterRegistry();
    counters.put(FallbackVerdict.NONE, counter(meters, "pending"));
    counters.put(FallbackVerdict.INSULT, counter(meters, "block_insult"));
    counters.put(FallbackVerdict.THREAT, counter(meters, "block_threat"));
    counters.put(FallbackVerdict.HATE, counter(meters, "block_hate"));
    counters.put(FallbackVerdict.SELF_HARM, counter(meters, "self_harm_alert"));
  }

  /** Precedencia: autolesión, amenaza, insulto. No pensado para extensión.
   * @param candidate texto crudo del candidato
   * @return la regla que coincidió, o NONE */
  @Override
  public FallbackVerdict evaluate(String candidate) {
    if (!enabled) {
      return FallbackVerdict.NONE;
    }
    FallbackVerdict verdict = classify(candidate == null ? "" : candidate);
    counters.get(verdict).increment();
    return verdict;
  }

  /** No pensado para extensión.
   * @return true si la autolesión se informa con categoría SELF_HARM */
  @Override
  public boolean alertsSelfHarm() {
    return selfHarmAlert;
  }

  /** No pensado para extensión.
   * @return el interruptor general del respaldo */
  @Override
  public boolean active() {
    return enabled;
  }

  private FallbackVerdict classify(String raw) {
    String cleaned = TRAILING_PUNCT.matcher(raw).replaceAll(" ");
    List<String> tokens = tokenize(MENTION.matcher(cleaned).replaceAll("vos"));
    if (tokens.isEmpty()) {
      return FallbackVerdict.NONE;
    }
    String text = " " + String.join(" ", tokens) + " ";
    if (anyFinds(selfHarm, text)) {
      return FallbackVerdict.SELF_HARM;
    }
    if (reported.foundIn(text, raw)) {
      return FallbackVerdict.NONE;
    }
    if (anyFinds(threats, text)) {
      return FallbackVerdict.THREAT;
    }
    if (isHate(tokens, text)) {
      return FallbackVerdict.HATE;
    }
    boolean friendlyTone = friendly.foundIn(text, raw) || LAUGHTER.matcher(text).find();
    if (isDirectedInsult(tokens) && !friendlyTone) {
      return FallbackVerdict.INSULT;
    }
    return FallbackVerdict.NONE;
  }

  /** Exige destinatario y agravio: una mención académica del grupo no alcanza.
   * @param tokens palabras normalizadas del candidato
   * @param text texto normalizado con espacios a los costados
   * @return true si hay un patrón derogatorio dirigido a un grupo */
  private boolean isHate(List<String> tokens, String text) {
    if (hatePatterns.isEmpty() || hateTargets.isEmpty()) {
      return false;
    }
    return anyFinds(hatePatterns, text) && hateTargets.stream().anyMatch(target -> contains(tokens, target));
  }

  private static boolean contains(List<String> tokens, List<String> sequence) {
    for (int start = 0; start < tokens.size(); start++) {
      if (matchesAt(tokens, sequence, start)) {
        return true;
      }
    }
    return false;
  }

  private boolean isDirectedInsult(List<String> tokens) {
    for (List<String> insult : insults) {
      for (int start = 0; start < tokens.size(); start++) {
        if (matchesAt(tokens, insult, start) && hasAddresseeBefore(tokens, start)) {
          return true;
        }
      }
    }
    return false;
  }

  /** @param tokens palabras normalizadas del candidato
   * @param insultStart posición de la primera palabra del insulto
   * @return true si un marcador termina hasta ADDRESSEE_WINDOW palabras
   *     antes de insultStart */
  private boolean hasAddresseeBefore(List<String> tokens, int insultStart) {
    for (List<String> marker : addressees) {
      for (int end = Math.max(0, insultStart - ADDRESSEE_WINDOW); end < insultStart; end++) {
        int start = end - marker.size() + 1;
        if (start >= 0 && matchesAt(tokens, marker, start)) {
          return true;
        }
      }
    }
    return false;
  }

  private static boolean matchesAt(List<String> tokens, List<String> sequence, int start) {
    return start + sequence.size() <= tokens.size()
        && tokens.subList(start, start + sequence.size()).equals(sequence);
  }

  private static boolean anyFinds(List<Pattern> patterns, String text) {
    return patterns.stream().anyMatch(pattern -> pattern.matcher(text).find());
  }

  private List<String> tokenize(String text) {
    return Arrays.stream(NON_ALNUM.split(normalizer.normalize(text)))
        .filter(token -> !token.isEmpty())
        .toList();
  }

  // ponytail: búsqueda lineal sobre ~100 entradas; pasar a Aho-Corasick como
  // ProfanityDetector si las listas superan las mil.
  private static List<Pattern> patterns(String path) {
    return lines(path).stream()
        .map(line -> Pattern.compile("(?<![a-z0-9])(?:" + line + ")(?![a-z0-9])"))
        .toList();
  }

  private List<List<String>> sequences(String path) {
    return lines(path).stream().map(this::tokenize).filter(seq -> !seq.isEmpty()).toList();
  }

  private Phrases phrases(String path) {
    List<String> entries = lines(path);
    return new Phrases(
        entries.stream()
            .filter(entry -> HAS_LETTER.matcher(entry).find())
            .map(entry -> " " + String.join(" ", tokenize(entry)) + " ")
            .toList(),
        entries.stream().filter(entry -> !HAS_LETTER.matcher(entry).find()).toList());
  }

  private static List<String> lines(String path) {
    ClassLoader loader = Thread.currentThread().getContextClassLoader();
    try (InputStream stream = loader.getResourceAsStream(path)) {
      if (stream == null) {
        throw new IllegalStateException("Falta la lista del respaldo sin IA: " + path);
      }
      return read(stream);
    } catch (IOException e) {
      throw new UncheckedIOException("No se pudo leer " + path, e);
    }
  }

  private static List<String> read(InputStream stream) throws IOException {
    try (BufferedReader reader =
        new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
      return reader.lines()
          .map(String::strip)
          .filter(line -> !line.isEmpty() && !line.startsWith("#"))
          .toList();
    }
  }

  private static Counter counter(MeterRegistry meters, String result) {
    return Counter.builder(METRIC)
        .description("Resultados del respaldo de moderación sin IA")
        .tag("result", result)
        .register(meters);
  }
}
