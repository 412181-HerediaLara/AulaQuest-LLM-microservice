package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusCoherence.Finding;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

/** Chequeo que decide si una política se puede activar (MOD-H12): el examen
 * tiene que ser coherente con la práctica. Dominio puro. Las reglas están en
 * docs/02-arquitectura-y-plataforma/12-moderacion-golden-coherente.md. */
public final class CorpusCoherenceCheck {

  /** Casos mínimos, en la práctica y en el examen, de una categoría protegida. */
  public static final int PROTECTED_MINIMUM = 3;

  private CorpusCoherenceCheck() {
  }

  /** @param policy política derivada del calibration set
   * @param calibration casos del calibration set
   * @param golden casos del golden set
   * @param firstPolicy true si no hubo política activa: el mínimo solo advierte
   * @return los hallazgos que bloquean y los que advierten
   * @throws IllegalArgumentException si un caso está en el set equivocado */
  public static CorpusCoherence check(CorpusPolicy policy, List<CorpusCase> calibration,
      List<CorpusCase> golden, boolean firstPolicy) {
    requireDataset(calibration, CorpusDataset.CALIBRATION);
    requireDataset(golden, CorpusDataset.GOLDEN);
    List<Finding> blocking = new ArrayList<>();
    List<Finding> warnings = new ArrayList<>();
    conflicts(policy, blocking);
    labels(policy, golden, blocking);
    overlaps(calibration, golden, blocking);
    outOfExam(policy, golden, warnings);
    coverage(policy, golden, warnings);
    protectedMinimum(calibration, golden, firstPolicy ? warnings : blocking);
    return new CorpusCoherence(blocking, warnings);
  }

  private static void requireDataset(List<CorpusCase> cases, CorpusDataset expected) {
    for (CorpusCase one : cases) {
      if (one.dataset() != expected) {
        throw new IllegalArgumentException(
            "El caso " + one.caseRef() + " no es del set " + expected);
      }
    }
  }

  private static void conflicts(CorpusPolicy policy, List<Finding> blocking) {
    for (CorpusPolicy.Conflict conflict : policy.conflicts()) {
      String detail = conflict.refsBySeverity().entrySet().stream()
          .sorted(Map.Entry.comparingByKey())
          .map(e -> String.join(", ", e.getValue()) + " en " + e.getKey())
          .collect(Collectors.joining("; "));
      blocking.add(new Finding("category_not_unanimous", conflict.category(), detail));
    }
  }

  private static void labels(CorpusPolicy policy, List<CorpusCase> golden, List<Finding> blocking) {
    for (CorpusCase exam : golden) {
      ModerationSeverity wanted = policy.severityByCategory().get(exam.label().category());
      if (wanted != null && wanted != exam.label().severity()) {
        blocking.add(new Finding("golden_label_mismatch", exam.caseRef(),
            exam.label().category() + ": el golden dice " + exam.label().severity()
                + " y la política " + wanted));
      }
    }
  }

  private static void overlaps(List<CorpusCase> calibration, List<CorpusCase> golden,
      List<Finding> blocking) {
    for (CorpusCase exam : golden) {
      for (CorpusCase practice : calibration) {
        if (CorpusOverlap.overlaps(practice.candidate(), exam.candidate())) {
          blocking.add(new Finding("message_in_both_sets", exam.caseRef(),
              "coincide con el caso " + practice.caseRef() + " del calibration set"));
        }
      }
    }
  }

  private static void outOfExam(CorpusPolicy policy, List<CorpusCase> golden,
      List<Finding> warnings) {
    Set<String> conflicting = policy.conflicts().stream()
        .map(CorpusPolicy.Conflict::category).collect(Collectors.toSet());
    Map<String, List<String>> orphans = golden.stream()
        .filter(exam -> !policy.severityByCategory().containsKey(exam.label().category())
            && !conflicting.contains(exam.label().category()))
        .collect(Collectors.groupingBy(exam -> exam.label().category(), TreeMap::new,
            Collectors.mapping(CorpusCase::caseRef, Collectors.toList())));
    orphans.forEach((category, refs) -> warnings.add(orphan(category, refs)));
  }

  private static Finding orphan(String category, List<String> refs) {
    return new Finding("exam_cases_without_policy", category,
        "salen del examen: " + String.join(", ", refs));
  }

  private static void coverage(CorpusPolicy policy, List<CorpusCase> golden,
      List<Finding> warnings) {
    Set<String> covered = golden.stream().map(c -> c.label().category())
        .collect(Collectors.toSet());
    policy.severityByCategory().keySet().stream().sorted()
        .filter(category -> !covered.contains(category))
        .forEach(category -> warnings.add(new Finding("no_golden_coverage", category,
            "la categoría no tiene casos en el golden set")));
  }

  private static void protectedMinimum(List<CorpusCase> calibration, List<CorpusCase> golden,
      List<Finding> target) {
    for (String category : CorpusCategories.names()) {
      if (!CorpusCategories.isProtected(category)) {
        continue;
      }
      long practice = count(calibration, category);
      long exam = count(golden, category);
      if (practice < PROTECTED_MINIMUM || exam < PROTECTED_MINIMUM) {
        target.add(new Finding("protected_below_minimum", category,
            "calibration " + practice + ", golden " + exam + ", mínimo " + PROTECTED_MINIMUM));
      }
    }
  }

  private static long count(List<CorpusCase> cases, String category) {
    return cases.stream().filter(c -> c.label().category().equals(category)).count();
  }
}
