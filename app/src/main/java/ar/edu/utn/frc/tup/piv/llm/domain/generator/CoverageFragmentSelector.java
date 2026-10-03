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

  private CoverageFragmentSelector() { }

  /** Elige un fragmento distinto para cada lugar del plan.
   * @param documents candidatos por documento, ya filtrados
   * @param focusTopic tema de foco opcional
   * @param plan plan del parcial
   * @param seed semilla del sorteo de qué fragmento ocupa cada lugar
   * @return una asignación por lugar, en el orden del plan */
  public static List<QuestionAssignment> select(
      List<DocumentCandidates> documents, String focusTopic, ExamPlan plan, long seed) {
    Map<UUID, List<SourceFragment>> usable = usableByDocument(documents);
    int available = usable.values().stream().mapToInt(List::size).sum();
    if (available < plan.size()) {
      throw new InsufficientMaterialException(plan.size(), available);
    }
    Map<UUID, Long> weights = new LinkedHashMap<>();
    Map<UUID, Integer> caps = new LinkedHashMap<>();
    usable.forEach(
        (documentId, fragments) -> {
          weights.put(documentId, contentWeight(fragments));
          caps.put(documentId, fragments.size());
        });
    Map<UUID, Integer> quotas = Apportionment.largestRemainderCapped(plan.size(), weights, caps);
    Set<String> tokens = focusTokens(focusTopic);
    List<SourceFragment> picks = new ArrayList<>();
    quotas.forEach(
        (documentId, quota) -> picks.addAll(spreadPicks(usable.get(documentId), quota, tokens)));
    Collections.shuffle(picks, new Random(seed));
    return IntStream.range(0, plan.size())
        .mapToObj(index -> new QuestionAssignment(plan.slots().get(index), picks.get(index)))
        .toList();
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
