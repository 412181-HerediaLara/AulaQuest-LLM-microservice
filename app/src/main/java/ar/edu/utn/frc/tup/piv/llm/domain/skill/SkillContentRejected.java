package ar.edu.utn.frc.tup.piv.llm.domain.skill;

/** Safe domain error for content that cannot be used as a declarative skill. */
public final class SkillContentRejected extends RuntimeException {
  private static final long serialVersionUID = 1L;
  /** Stable HTTP/application error code. */
  private final String rejectionCode;
  /** Non-sensitive rule identifier. */
  private final String rejectionRule;

  /** Creates a safe rejection without including candidate content.
   * @param codeParam stable error code
   * @param ruleCodeParam safe rule identifier
   */
  public SkillContentRejected(String codeParam, String ruleCodeParam) {
    super("Skill content rejected: " + codeParam);
    this.rejectionCode = codeParam;
    this.rejectionRule = ruleCodeParam;
  }

  /** @return stable error code */
  public String code() {
    return rejectionCode;
  }

  /** @return safe rule identifier */
  public String ruleCode() {
    return rejectionRule;
  }
}
