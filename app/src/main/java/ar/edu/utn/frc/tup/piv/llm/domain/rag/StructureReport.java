package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.List;

/** Resultado de validar la estructura de un repositorio.
 * @param issues problemas detectados; vacío si la estructura es válida */
public record StructureReport(List<StructureIssue> issues) {

  /** Constructor defensivo: la lista nunca es nula.
   * @param issuesParam problemas detectados */
  public StructureReport {
    issues = issues == null ? List.of() : List.copyOf(issues);
  }

  /** @return {@code true} si no hay problemas */
  public boolean valid() {
    return issues.isEmpty();
  }
}
