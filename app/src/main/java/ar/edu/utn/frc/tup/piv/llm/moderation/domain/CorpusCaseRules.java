package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.util.List;

/** Reglas de negocio de un caso del corpus (MOD-H09). Cada incumplimiento
 * lanza {@link CorpusRuleViolation} con un mensaje fijo. */
public final class CorpusCaseRules {

  /** Casos que necesita una categoría para poder perder uno. */
  private static final int CASES_NEEDED_TO_LOSE_ONE = 2;

  private CorpusCaseRules() {
  }

  /** Reglas del caso por sí solo.
   * @param corpusCase caso a validar
   * @throws CorpusRuleViolation si la categoría no existe, el bloqueo no
   *     coincide con la severidad, una categoría protegida quedaría en baja o
   *     la severidad no es la de su categoría */
  public static void validate(CorpusCase corpusCase) {
    CorpusCase.Label label = corpusCase.label();
    if (!CorpusCategories.isKnown(label.category())) {
      throw new CorpusRuleViolation("unknown_category",
          "La categoría no existe en el corpus");
    }
    boolean blocks = label.severity() != ModerationSeverity.BAJA;
    if (label.block() != blocks) {
      throw new CorpusRuleViolation("block_severity_mismatch",
          "expected_block no coincide con la severidad esperada");
    }
    if (CorpusCategories.isProtected(label.category())
        && label.severity() == ModerationSeverity.BAJA) {
      throw new CorpusRuleViolation("protected_category_low",
          "Una categoría protegida no puede quedar en severidad baja");
    }
    if (label.severity() != CorpusCategories.severityOf(label.category())) {
      throw new CorpusRuleViolation("severity_category_mismatch",
          "La severidad debe ser la de su categoría; cambiarla es política");
    }
  }

  /** Solo el set de calibración se edita.
   * @param corpusCase caso a modificar o borrar
   * @throws CorpusRuleViolation si es del golden set */
  public static void requireEditable(CorpusCase corpusCase) {
    if (corpusCase.dataset() != CorpusDataset.CALIBRATION) {
      throw new CorpusRuleViolation("golden_read_only",
          "El golden set es de solo lectura");
    }
  }

  /** El mensaje no puede estar, ni casi idéntico, en el golden set (D-8).
   * @param candidate mensaje que se quiere guardar
   * @param golden casos del golden set
   * @throws CorpusRuleViolation si coincide con alguno */
  public static void requireNoGoldenOverlap(String candidate,
      List<CorpusCase> golden) {
    for (CorpusCase exam : golden) {
      if (CorpusOverlap.overlaps(candidate, exam.candidate())) {
        throw new CorpusRuleViolation("overlaps_golden",
            "El mensaje ya está (o es casi idéntico) en el golden set: "
                + exam.caseRef());
      }
    }
  }

  /** El mensaje de un caso nuevo del golden no puede estar, ni casi idéntico,
   * en el calibration set (D-8).
   * @param candidate mensaje que se quiere guardar
   * @param calibration casos del calibration set
   * @throws CorpusRuleViolation si coincide con alguno */
  public static void requireNoCalibrationOverlap(String candidate,
      List<CorpusCase> calibration) {
    for (CorpusCase practice : calibration) {
      if (CorpusOverlap.overlaps(practice.candidate(), candidate)) {
        throw new CorpusRuleViolation("overlaps_calibration",
            "El mensaje ya está (o es casi idéntico) en el calibration set: "
                + practice.caseRef());
      }
    }
  }

  /** Una categoría no puede quedar sin casos de calibración.
   * @param casesInCategory casos de calibración que hoy tiene la categoría
   * @throws CorpusRuleViolation si el caso afectado es el último */
  public static void requireSpareCase(long casesInCategory) {
    if (casesInCategory < CASES_NEEDED_TO_LOSE_ONE) {
      throw new CorpusRuleViolation("category_would_be_empty",
          "La categoría quedaría sin casos de calibración");
    }
  }
}
