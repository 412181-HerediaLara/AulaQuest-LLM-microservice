package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.util.regex.Pattern;

/** The evaluator answered, but the JSON breaks the explained-score schema.
 * Besides the message it carries a closed code and, when it applies, the
 * rubric dimension, so an operator can tell why an attempt was deferred
 * without the log ever holding the model's text. */
public class EvaluatorSchemaViolation extends InvalidModelResponseException {
  /** Serialization identifier for this domain exception. */
  private static final long serialVersionUID = 1L;
  /** Shape of a dimension key that is safe to log. */
  private static final Pattern SAFE_KEY = Pattern.compile("[a-zA-Z0-9_]{1,40}");

  /** What part of the schema the response broke. */
  public enum Violation {
    /** Empty answer. */
    EMPTY,
    /** The text is not JSON. */
    NOT_JSON,
    /** The JSON is not an object. */
    NOT_OBJECT,
    /** The rubric has no dimensions to score. */
    NO_DIMENSIONS,
    /** A dimension score is missing, not an integer or out of 0-100. */
    SCORE_INVALID,
    /** The justification object is missing. */
    JUSTIFICATION_OBJECT_MISSING,
    /** The justification of a dimension is missing or blank. */
    JUSTIFICATION_MISSING,
    /** The justification of a dimension is longer than the allowed maximum. */
    JUSTIFICATION_TOO_LONG,
    /** There are justifications for dimensions the rubric does not have. */
    JUSTIFICATION_EXTRA_KEYS,
    /** The confidence is missing or outside 0-1. */
    CONFIDENCE_INVALID,
    /** The answer has a field the schema does not define. */
    UNKNOWN_FIELD
  }

  /** Broken rule. */
  private final Violation rule;
  /** Rubric dimension involved; empty when none or unsafe to log. */
  private final String dimensionKey;

  /** @param violationParam broken rule
   * @param dimension rubric dimension involved, or {@code null}
   * @param message detail of the failure
   * @param cause original parsing failure, or {@code null} */
  public EvaluatorSchemaViolation(
      Violation violationParam, String dimension, String message, Throwable cause) {
    super(message, cause);
    this.rule = violationParam;
    this.dimensionKey = safeKey(dimension);
  }

  private static String safeKey(String dimension) {
    return dimension != null && SAFE_KEY.matcher(dimension).matches() ? dimension : "";
  }

  /** @return the broken rule */
  public Violation violation() {
    return rule;
  }

  /** @return the dimension involved, or empty when none or unsafe to log */
  public String dimension() {
    return dimensionKey;
  }
}
