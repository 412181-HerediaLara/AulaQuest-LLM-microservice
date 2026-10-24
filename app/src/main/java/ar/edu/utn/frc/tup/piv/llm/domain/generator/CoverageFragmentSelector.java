package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * Asigna un fragmento a cada lugar del plan por cobertura y no por
 * similitud: las preguntas se reparten entre los documentos en proporción a
 * su contenido y, dentro de cada uno, se eligen fragmentos distintos y
 * repartidos por el rango. El tema de foco solo decide qué fragmento se
 * prefiere dentro de cada tramo, sin romper el reparto.
 */
public final class CoverageFragmentSelector {

  /** Largo mínimo de una palabra del foco para contar como pista. */
  private static final int MIN_FOCUS_TOKEN_CHARS = 3;
  /** Marcas diacríticas que se descartan al comparar. */
  private static final Pattern DIACRITICS = Pattern.compile("\\p{M}+");
  /** Separador de palabras. */
  private static final Pattern NON_WORD = Pattern.compile("[^\\p{L}\\p{N}]+");
  /** Marcadores típicos de portada o índice. */
  private static final Pattern COVER_MARKER = Pattern.compile(
      "\\b(unidad|materia|profesor|profesora|indice|contenido|tabla de contenido|"
          + "facultad|universidad|apunte|trabajo practico)\\b");
  /** Un año suelto también delata una portada. */
  private static final Pattern YEAR = Pattern.compile("\\b(19|20)\\d{2}\\b");
  /** Fin de oración: una página con prosa completa no es portada. */
  private static final Pattern SENTENCE_END = Pattern.compile("[.!?](\\s|$)");
  /** Palabras del español que no aportan contenido. */
  private static final Set<String> STOPWORDS = Set.of(
      "a", "al", "algo", "ante", "con", "como", "de", "del", "el", "ella", "en", "es", "esa",
      "ese", "esta", "este", "la", "las", "lo", "los", "mas", "me", "mi", "no", "o", "para",
      "pero", "por", "que", "se", "si", "sin", "sobre", "son", "su", "sus", "te", "un", "una",
      "uno", "y", "ya");

  private CoverageFragmentSelector() { }

  /** Elige un fragmento distinto para cada lugar del plan con el filtro de
   * material de bajo contenido activo por defecto.
   * @param documents candidatos por documento, ya filtrados
   * @param focusTopic tema de foco opcional
   * @param plan plan del parcial
   * @param seed semilla del sorteo de qué fragmento ocupa cada lugar
   * @return una asignación por lugar, en el orden del plan */
  public static List<QuestionAssignment> select(
      List<DocumentCandidates> documents, String focusTopic, ExamPlan plan, long seed) {
    return select(documents, focusTopic, plan, seed, true, 25);
  }

  /** Elige un fragmento distinto para cada lugar del plan.
   * @param documents candidatos por documento, ya filtrados
   * @param focusTopic tema de foco opcional
   * @param plan plan del parcial
   * @param seed semilla del sorteo de qué fragmento ocupa cada lugar
   * @param coverFilterEnabled si se descartan portada e índice cuando alcanza el material
   * @param minInformativeWords mínimo de palabras de contenido
   * @return una asignación por lugar, en el orden del plan */
  public static List<QuestionAssignment> select(
      List<DocumentCandidates> documents, String focusTopic, ExamPlan plan, long seed,
      boolean coverFilterEnabled, int minInformativeWords) {
    Map<UUID, List<SourceFragment>> usable = usableByDocument(documents);
    Map<UUID, List<SourceFragment>> selected =
        choose(usable, plan, coverFilterEnabled, Math.max(1, minInformativeWords));
    int available = selected.values().stream().mapToInt(List::size).sum();
    if (available < plan.size()) {
      throw new InsufficientMaterialException(plan.size(), available);
    }
    Map<UUID, Long> weights = new LinkedHashMap<>();
    Map<UUID, Integer> caps = new LinkedHashMap<>();
    selected.forEach(
        (documentId, fragments) -> {
          weights.put(documentId, contentWeight(fragments));
          caps.put(documentId, fragments.size());
        });
    Map<UUID, Integer> quotas = Apportionment.largestRemainderCapped(plan.size(), weights, caps);
    Set<String> tokens = focusTokens(focusTopic);
    List<SourceFragment> picks = new ArrayList<>();
    quotas.forEach(
        (documentId, quota) -> picks.addAll(spreadPicks(selected.get(documentId), quota, tokens)));
    Collections.shuffle(picks, new Random(seed));
    return IntStream.range(0, plan.size())
        .mapToObj(index -> new QuestionAssignment(plan.slots().get(index), picks.get(index)))
        .toList();
  }

  /** Usa solo material informativo si alcanza para el plan; si no, completa con
   * todo el material para no fallar por un filtro demasiado agresivo.
   * @param usable fragmentos por documento
   * @param plan plan del parcial
   * @param coverFilterEnabled interruptor del filtro
   * @param minInformativeWords mínimo de palabras de contenido
   * @return el material sobre el que se reparte el plan */
  private static Map<UUID, List<SourceFragment>> choose(
      Map<UUID, List<SourceFragment>> usable,
      ExamPlan plan, boolean coverFilterEnabled, int minInformativeWords) {
    if (!coverFilterEnabled) {
      return usable;
    }
    Map<UUID, List<SourceFragment>> informative = new LinkedHashMap<>();
    usable.forEach((documentId, fragments) -> {
      List<SourceFragment> kept = fragments.stream()
          .filter(fragment -> !isLowInformation(fragment, minInformativeWords))
          .toList();
      if (!kept.isEmpty()) {
        informative.put(documentId, kept);
      }
    });
    int available = informative.values().stream().mapToInt(List::size).sum();
    return available >= plan.size() ? informative : usable;
  }

  /** Una página de portada, índice o con poco texto de contenido.
   * @param fragment fragmento a evaluar
   * @param minInformativeWords mínimo de palabras de contenido
   * @return {@code true} si el fragmento no sirve para armar una pregunta */
  public static boolean isLowInformation(SourceFragment fragment, int minInformativeWords) {
    if (fragment == null || fragment.text() == null || fragment.text().isBlank()) {
      return true;
    }
    String normalized = normalize(fragment.text());
    long contentWords = Stream.of(NON_WORD.split(normalized))
        .filter(word -> word.length() >= 3 && !STOPWORDS.contains(word))
        .count();
    if (contentWords < Math.max(1, minInformativeWords)) {
      return true;
    }
    boolean coverPage = fragment.pageNumber() == 1
        && (COVER_MARKER.matcher(normalized).find() || YEAR.matcher(normalized).find())
        && !SENTENCE_END.matcher(normalized).find();
    return coverPage;
  }

  private static long contentWeight(List<SourceFragment> fragments) {
    return fragments.stream().mapToLong(fragment -> fragment.text().length()).sum();
  }

  // Descarta fragmentos vacíos o repetidos y los ordena por página y posición.
  private static Map<UUID, List<SourceFragment>> usableByDocument(
      List<DocumentCandidates> documents) {
    Set<UUID> seen = new HashSet<>();
    return documents.stream()
        .collect(
            Collectors.toMap(
                DocumentCandidates::documentId,
                candidates -> keep(candidates, seen),
                (first, second) -> Stream.concat(first.stream(), second.stream()).toList(),
                LinkedHashMap::new));
  }

  private static List<SourceFragment> keep(DocumentCandidates candidates, Set<UUID> seen) {
    return candidates.fragments().stream()
        .filter(fragment -> fragment.text() != null && !fragment.text().isBlank())
        .filter(fragment -> seen.add(fragment.id()))
        .sorted(
            Comparator.comparingInt(SourceFragment::pageNumber)
                .thenComparingInt(SourceFragment::chunkIndex))
        .toList();
  }

  // Divide los candidatos en tramos contiguos y elige uno por tramo.
  private static List<SourceFragment> spreadPicks(
      List<SourceFragment> ordered, int count, Set<String> tokens) {
    int size = ordered.size();
    return IntStream.range(0, count)
        .mapToObj(
            index ->
                bestOf(ordered.subList(index * size / count, (index + 1) * size / count), tokens))
        .toList();
  }

  // Más palabras del foco; ante un empate, el primero del tramo.
  private static SourceFragment bestOf(List<SourceFragment> segment, Set<String> tokens) {
    return segment.stream()
        .max(Comparator.comparingInt(fragment -> focusScore(fragment.text(), tokens)))
        .orElseThrow();
  }

  private static int focusScore(String text, Set<String> tokens) {
    if (tokens.isEmpty()) {
      return 0;
    }
    String normalized = normalize(text);
    return (int) tokens.stream().filter(normalized::contains).count();
  }

  private static Set<String> focusTokens(String focusTopic) {
    if (focusTopic == null) {
      return Set.of();
    }
    return Stream.of(NON_WORD.split(normalize(focusTopic)))
        .filter(token -> token.length() >= MIN_FOCUS_TOKEN_CHARS)
        .collect(Collectors.toCollection(LinkedHashSet::new));
  }

  private static String normalize(String text) {
    String decomposed = Normalizer.normalize(text, Normalizer.Form.NFD);
    return DIACRITICS.matcher(decomposed).replaceAll("").toLowerCase(Locale.ROOT);
  }
}
