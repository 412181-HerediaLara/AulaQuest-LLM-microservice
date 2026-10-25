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

  /** Largo mínimo de una palabra del foco. */
  private static final int MIN_FOCUS_TOKEN_CHARS = 3;
  /** Largo mínimo de una palabra de contenido. */
  private static final int MIN_CONTENT_WORD_CHARS = 3;
  /** Tope por defecto de palabras de contenido. */
  public static final int DEFAULT_MIN_INFORMATIVE_WORDS = 25;
  /** Mínimo de palabras de contenido admitido. */
  private static final int MIN_INFORMATIVE_WORDS = 1;
  /** Número de la primera página. */
  private static final int FIRST_PAGE = 1;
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
  /** En el relleno, el bajo contenido va antes que la portada. */
  private static final Comparator<SourceFragment> LOW_FIRST =
      Comparator.comparing(CoverageFragmentSelector::isCoverPage)
          .thenComparingInt(SourceFragment::pageNumber)
          .thenComparingInt(SourceFragment::chunkIndex);

  private CoverageFragmentSelector() { }

  /** Filtro de material de bajo contenido.
   * @param enabled si se descarta portada e índice
   * @param minInformativeWords mínimo de palabras de contenido */
  public record CoverFilter(boolean enabled, int minInformativeWords) {
    /** @throws IllegalArgumentException si el mínimo no es positivo */
    public CoverFilter {
      if (minInformativeWords < MIN_INFORMATIVE_WORDS) {
        throw new IllegalArgumentException("minInformativeWords debe ser positivo");
      }
    }
  }

  /** @param documents candidatos por documento
   * @param focusTopic tema de foco opcional
   * @param plan plan del parcial
   * @param seed semilla del sorteo
   * @return una asignación por lugar */
  public static List<QuestionAssignment> select(
      List<DocumentCandidates> documents, String focusTopic, ExamPlan plan, long seed) {
    return select(documents, focusTopic, plan, seed,
        new CoverFilter(true, DEFAULT_MIN_INFORMATIVE_WORDS));
  }

  /** @param documents candidatos por documento
   * @param focusTopic tema de foco opcional
   * @param plan plan del parcial
   * @param seed semilla del sorteo
   * @param filter filtro de bajo contenido
   * @return una asignación por lugar */
  public static List<QuestionAssignment> select(
      List<DocumentCandidates> documents, String focusTopic, ExamPlan plan, long seed,
      CoverFilter filter) {
    Map<UUID, List<SourceFragment>> usable = usableByDocument(documents);
    int available = count(usable);
    if (available < plan.size()) {
      throw new InsufficientMaterialException(plan.size(), available);
    }
    Set<String> tokens = focusTokens(focusTopic);
    List<SourceFragment> picks = selectPicks(usable, plan.size(), filter, tokens);
    Collections.shuffle(picks, new Random(seed));
    return IntStream.range(0, plan.size())
        .mapToObj(index -> new QuestionAssignment(plan.slots().get(index), picks.get(index)))
        .toList();
  }

  private static List<SourceFragment> selectPicks(
      Map<UUID, List<SourceFragment>> usable, int planned, CoverFilter filter,
      Set<String> tokens) {
    if (!filter.enabled()) {
      return pick(usable, planned, tokens);
    }
    Map<UUID, List<SourceFragment>> informative = filter(usable, filter, false);
    int informativeCount = count(informative);
    List<SourceFragment> picks = new ArrayList<>(
        pick(informative, Math.min(informativeCount, planned), tokens));
    int missing = planned - picks.size();
    if (missing > 0) {
      Map<UUID, List<SourceFragment>> low = filter(usable, filter, true);
      picks.addAll(pick(sortLow(low), missing, tokens));
    }
    return picks;
  }

  private static Map<UUID, List<SourceFragment>> sortLow(
      Map<UUID, List<SourceFragment>> low) {
    Map<UUID, List<SourceFragment>> result = new LinkedHashMap<>();
    low.forEach((documentId, fragments) ->
        result.put(documentId, fragments.stream().sorted(LOW_FIRST).toList()));
    return result;
  }

  private static Map<UUID, List<SourceFragment>> filter(
      Map<UUID, List<SourceFragment>> usable, CoverFilter filter, boolean low) {
    Map<UUID, List<SourceFragment>> result = new LinkedHashMap<>();
    usable.forEach((documentId, fragments) -> {
      List<SourceFragment> kept = fragments.stream()
          .filter(fragment -> isLowInformation(fragment, filter.minInformativeWords()) == low)
          .toList();
      if (!kept.isEmpty()) {
        result.put(documentId, kept);
      }
    });
    return result;
  }

  private static List<SourceFragment> pick(
      Map<UUID, List<SourceFragment>> fragments, int count, Set<String> tokens) {
    if (count <= 0 || fragments.isEmpty()) {
      return List.of();
    }
    Map<UUID, Long> weights = new LinkedHashMap<>();
    Map<UUID, Integer> caps = new LinkedHashMap<>();
    fragments.forEach(
        (documentId, list) -> {
          weights.put(documentId, contentWeight(list));
          caps.put(documentId, list.size());
        });
    Map<UUID, Integer> quotas = Apportionment.largestRemainderCapped(count, weights, caps);
    List<SourceFragment> picks = new ArrayList<>();
    quotas.forEach(
        (documentId, quota) ->
            picks.addAll(spreadPicks(fragments.get(documentId), quota, tokens)));
    return picks;
  }

  private static int count(Map<UUID, List<SourceFragment>> fragments) {
    return fragments.values().stream().mapToInt(List::size).sum();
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
        .filter(word -> word.length() >= MIN_CONTENT_WORD_CHARS
            && !STOPWORDS.contains(word))
        .count();
    return contentWords < minInformativeWords || isCoverPage(fragment);
  }

  private static boolean isCoverPage(SourceFragment fragment) {
    if (fragment.pageNumber() != FIRST_PAGE) {
      return false;
    }
    String normalized = normalize(fragment.text());
    return (COVER_MARKER.matcher(normalized).find() || YEAR.matcher(normalized).find())
        && !SENTENCE_END.matcher(normalized).find();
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
