package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

/** Global AI administration groups: each one pairs the organization-scoped read code with the
 * platform-scoped write code of the same area. */
public enum AdminGroup {
  /** Consumption and gateway usage. */
  CONSUMPTION("llm.consumption.read", "llm.consumption.write"),
  /** Provider adapters, credentials, deployments and secret store. */
  PROVIDER("llm.provider.read", "llm.provider.write"),
  /** Evaluator model catalogue. */
  CATALOG("llm.catalog.read", "llm.catalog.write"),
  /** Moderation policy. */
  POLICY("llm.policy.read", "llm.policy.write");

  /** Permission that grants reading the group. */
  private final String readCode;
  /** Permission that grants changing the group; it implies reading. */
  private final String writeCode;

  AdminGroup(String readCodeParam, String writeCodeParam) {
    this.readCode = readCodeParam;
    this.writeCode = writeCodeParam;
  }

  /** @return the read permission code */
  public String readCode() {
    return readCode;
  }

  /** @return the write permission code */
  public String writeCode() {
    return writeCode;
  }
}
