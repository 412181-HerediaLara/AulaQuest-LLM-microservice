package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.GoldenChange.Kind;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Operaciones puras sobre las etiquetas del golden (MOD-H12): su hash, el
 * reetiquetado según una política y el diff entre dos versiones. */
public final class GoldenLabels {

  private GoldenLabels() {
  }

  /** @param golden casos del golden
   * @return hash de (referencia, categoría, severidad) de cada caso; no
   *     depende del orden ni de los textos */
  public static String hash(List<CorpusCase> golden) {
    return Digests.sha256(golden.stream()
        .sorted(Comparator.comparing(CorpusCase::caseRef))
        .map(c -> c.caseRef() + "|" + c.label().category() + "|" + c.label().severity())
        .collect(Collectors.joining("\n")));
  }

  /** Reasigna la severidad de cada caso según la de su categoría. Los textos
   * no cambian; un caso de una categoría sin política queda igual.
   * @param golden casos del golden
   * @param policy política unánime
   * @return los mismos casos con las etiquetas de la política */
  public static List<CorpusCase> relabel(List<CorpusCase> golden, CorpusPolicy policy) {
    return golden.stream().map(c -> relabel(c, policy)).toList();
  }

  /** @param before foto de la versión anterior
   * @param after casos de la versión nueva
   * @return casos nuevos, que salieron o que cambiaron de severidad */
  public static List<GoldenChange> diff(List<CorpusCase> before, List<CorpusCase> after) {
    Map<String, ModerationSeverity> was = bySeverity(before);
    Map<String, ModerationSeverity> now = bySeverity(after);
    Stream<GoldenChange> added = now.keySet().stream().filter(ref -> !was.containsKey(ref))
        .map(ref -> change(ref, Kind.ADDED, null, now.get(ref)));
    Stream<GoldenChange> removed = was.keySet().stream().filter(ref -> !now.containsKey(ref))
        .map(ref -> change(ref, Kind.REMOVED, was.get(ref), null));
    Stream<GoldenChange> relabeled = now.keySet().stream()
        .filter(ref -> was.containsKey(ref) && was.get(ref) != now.get(ref))
        .map(ref -> change(ref, Kind.RELABELED, was.get(ref), now.get(ref)));
    return Stream.of(added, removed, relabeled).flatMap(Function.identity())
        .sorted(Comparator.comparing(GoldenChange::caseRef)).toList();
  }

  private static Map<String, ModerationSeverity> bySeverity(List<CorpusCase> cases) {
    return cases.stream().collect(
        Collectors.toMap(CorpusCase::caseRef, c -> c.label().severity()));
  }

  private static GoldenChange change(
      String ref, Kind kind, ModerationSeverity from, ModerationSeverity to) {
    return new GoldenChange(ref, kind, from, to);
  }

  private static CorpusCase relabel(CorpusCase one, CorpusPolicy policy) {
    ModerationSeverity wanted = policy.severityByCategory().get(one.label().category());
    if (wanted == null || wanted == one.label().severity()) {
      return one;
    }
    CorpusCase.Label old = one.label();
    return new CorpusCase(one.id(), one.caseRef(), one.dataset(), one.candidate(),
        one.context(), new CorpusCase.Label(old.category(), wanted,
            wanted != ModerationSeverity.BAJA, old.doubtful(), old.notes(),
            old.secondAnnotation()));
  }
}
