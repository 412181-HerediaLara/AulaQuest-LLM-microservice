package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.List;

/** Resultado de validar la estructura de un repositorio.
 * @param issues problemas detectados; vacío si es válida */
public record StructureReport(List<StructureIssue> issues) {

  /** @param issuesParam problemas detectados */
  public StructureReport(List<StructureIssue> issues) {
    this.issues = issues == null ? List.of() : List.copyOf(issues);
  }

  /** @return {@code true} si no hay problemas */
  public boolean valid() {
    return issues.isEmpty();
  }
}
