package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.List;

/** Metadata compartida de los materiales que vienen de un repositorio. */
public final class RepositoryMetadata {

  private RepositoryMetadata() { }

  /** @param pages páginas extraídas
   * @return la revisión de la primera página que la declare, o {@code null} */
  public static String revision(List<ExtractedPage> pages) {
    if (pages == null) {
      return null;
    }
    return pages.stream()
        .map(ExtractedPage::sourceRevision)
        .filter(value -> value != null && !value.isBlank())
        .findFirst()
        .orElse(null);
  }
}
