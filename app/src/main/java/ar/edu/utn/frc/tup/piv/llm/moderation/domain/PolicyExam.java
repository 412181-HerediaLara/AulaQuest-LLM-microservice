package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Examen de una política contra el golden (MOD-H10b): reproduce lo que
 * responde un proveedor con la política de una versión y mide cuánto acierta.
 * Usa respuestas ya guardadas, no llama a nadie. Dominio puro. */
public final class PolicyExam {

  private PolicyExam() { }

  /** Cuentas del examen en curso. */
  private static final class Counts {
    /** Casos que deben bloquearse. */
    private int blocking;
    /** De esos, los que se bloquearon. */
    private int blocked;
    /** De esos, los que quedaron con la severidad esperada. */
    private int hits;
    /** Casos que no debían bloquearse y se bloquearon. */
    private final List<String> falsePositives = new ArrayList<>();
    /** Casos que debían bloquearse y no se bloquearon. */
    private final List<String> missedBlocks = new ArrayList<>();
  }

  /** @param policy política de la versión examinada
   * @param provider proveedor cuyas respuestas se usan
   * @param pairing política y golden con los que se rinde
   * @param cases casos del golden pareado
   * @param answers respuestas del proveedor, por referencia de caso
   * @return el examen, sin textos
   * @throws IllegalArgumentException si falta la respuesta de algún caso */
  public static ExamResult run(
      SeverityClassifier policy,
      String provider,
      ExamResult.Pairing pairing,
      List<CorpusCase> cases,
      Map<String, ClassificationResult> answers) {
    Counts counts = new Counts();
    for (CorpusCase one : cases) {
      ClassificationResult answer = answers.get(one.caseRef());
      if (answer == null) {
        throw new IllegalArgumentException("Falta la respuesta del caso " + one.caseRef());
      }
      tally(counts, one, policy.assess(answer));
    }
    return new ExamResult(
        pairing,
        provider,
        new ExamResult.Tally(cases.size(), counts.blocking, counts.blocked, counts.hits),
        new ExamResult.Failures(counts.falsePositives, counts.missedBlocks),
        null);
  }

  private static void tally(Counts counts, CorpusCase one, ProviderVerdict verdict) {
    if (one.label().block()) {
      counts.blocking++;
      if (verdict.blocks()) {
        counts.blocked++;
        counts.hits += verdict.severity() == one.label().severity() ? 1 : 0;
      } else {
        counts.missedBlocks.add(one.caseRef());
      }
    } else if (verdict.blocks()) {
      counts.falsePositives.add(one.caseRef());
    }
  }
}
