package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.application.service.CourseGoldenSetService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseRubricPackService.PackVersion;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ProposedGoldenCase;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ProposedGoldenCase.Turn;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricBundle;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.CourseGoldenSetView;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetDetail.CaseItem;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Pattern;

/** Dice si un bundle es lo mismo que ya tiene la versión base: criterios,
 * niveles y casos del golden set con que se publicó. */
final class BundleBaseComparison {
  /** Separador de campos, que no aparece en texto normalizado. */
  private static final String SEP = "\u001f";
  /** Espacios repetidos. */
  private static final Pattern SPACES = Pattern.compile("\\s+");

  private BundleBaseComparison() {
  }

  /** @param goldenSets golden sets del curso
   * @param courseId curso
   * @param base versión publicada de la que se parte
   * @param bundle bundle validado
   * @return {@code true} si criterios, niveles y casos son los de la base */
  static boolean isSameAsBase(CourseGoldenSetService goldenSets, UUID courseId, PackVersion base,
      RubricBundle bundle) {
    if (!RubricContentPrint.sameContent(base, bundle)) {
      return false;
    }
    var baseCases = baseCases(goldenSets, courseId, base.id());
    List<String> wanted = bundle.goldenCases().stream().map(BundleBaseComparison::line).sorted().toList();
    return !baseCases.isEmpty() && wanted.equals(baseCases.stream().sorted().toList());
  }

  private static List<String> baseCases(CourseGoldenSetService goldenSets, UUID courseId, UUID baseId) {
    return goldenSets.list(courseId).stream()
        .filter(g -> "PUBLISHED".equals(g.state()) && baseId.equals(g.preparedForRubricVersionId()))
        .max(Comparator.comparingInt(CourseGoldenSetView::version))
        .map(g -> goldenSets.get(courseId, g.id()).cases().stream().map(BundleBaseComparison::line).toList())
        .orElseGet(List::of);
  }

  private static String line(ProposedGoldenCase item) {
    List<String> turns = new ArrayList<>();
    for (Turn t : item.transcript()) {
      turns.add(text(t.role()) + SEP + text(t.content()));
    }
    return String.join(SEP, turns) + SEP + map(new TreeMap<>(item.referenceScores()))
        + SEP + map(new TreeMap<>(item.scoreJustifications()));
  }

  private static String line(CaseItem item) {
    List<String> turns = new ArrayList<>();
    if (item.transcript() != null) {
      item.transcript().forEach(t -> turns.add(text(t.path("role").asText("")) + SEP
          + text(t.path("content").asText(""))));
    }
    return String.join(SEP, turns) + SEP + node(item.referenceScores()) + SEP + node(item.scoreJustifications());
  }

  private static String node(JsonNode object) {
    SortedMap<String, Object> sorted = new TreeMap<>();
    if (object != null) {
      object.fields().forEachRemaining(e -> sorted.put(e.getKey(),
          e.getValue().isNumber() ? e.getValue().asInt() : e.getValue().asText("")));
    }
    return map(sorted);
  }

  private static String map(SortedMap<String, ?> sorted) {
    var out = new StringBuilder();
    sorted.forEach((k, v) -> out.append(k).append('=').append(v instanceof String s ? text(s) : v).append(SEP));
    return out.toString();
  }

  private static String text(String value) {
    return SPACES.matcher(value.strip()).replaceAll(" ").toLowerCase(Locale.ROOT);
  }
}
