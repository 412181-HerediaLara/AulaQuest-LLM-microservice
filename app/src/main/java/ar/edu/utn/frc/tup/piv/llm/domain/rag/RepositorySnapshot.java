package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.List;

/** Repositorio resuelto: revisión, páginas y manifiesto de archivos.
 * @param commitSha commit leído
 * @param canonicalUrl URL canónica
 * @param license licencia declarada, o {@code null}
 * @param pages páginas extraídas
 * @param files archivos detectados */
public record RepositorySnapshot(
    String commitSha,
    String canonicalUrl,
    String license,
    List<ExtractedPage> pages,
    List<RepositoryFile> files) {

  /** @param commitShaParam commit leído
   * @param canonicalUrlParam URL canónica
   * @param licenseParam licencia, o {@code null}
   * @param pagesParam páginas extraídas
   * @param filesParam archivos detectados */
  public RepositorySnapshot(
      String commitSha,
      String canonicalUrl,
      String license,
      List<ExtractedPage> pages,
      List<RepositoryFile> files) {
    if (commitSha == null || commitSha.isBlank()) {
      throw new IllegalArgumentException("La revisión del repositorio es obligatoria");
    }
    this.commitSha = commitSha;
    this.canonicalUrl = canonicalUrl;
    this.license = license;
    this.pages = pages == null ? List.of() : List.copyOf(pages);
    this.files = files == null ? List.of() : List.copyOf(files);
  }
}
