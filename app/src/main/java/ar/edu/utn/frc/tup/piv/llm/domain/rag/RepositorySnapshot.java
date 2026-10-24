package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.List;

/** Resultado de resolver y extraer un repositorio: la revisión fijada, el
 * material listo para indexar y el manifiesto de archivos.
 * @param commitSha commit SHA efectivamente leído
 * @param canonicalUrl URL canónica del repositorio y subdirectorio
 * @param license licencia declarada, o {@code null}
 * @param pages páginas extraídas, en orden
 * @param files manifiesto de archivos detectados (indexados y excluidos) */
public record RepositorySnapshot(
    String commitSha,
    String canonicalUrl,
    String license,
    List<ExtractedPage> pages,
    List<RepositoryFile> files) {

  /** Constructor defensivo: revisión y listas obligatorias.
   * @param commitShaParam commit SHA
   * @param canonicalUrlParam URL canónica
   * @param licenseParam licencia, o {@code null}
   * @param pagesParam páginas extraídas
   * @param filesParam manifiesto de archivos */
  public RepositorySnapshot {
    if (commitSha == null || commitSha.isBlank()) {
      throw new IllegalArgumentException("La revisión del repositorio es obligatoria");
    }
    pages = pages == null ? List.of() : List.copyOf(pages);
    files = files == null ? List.of() : List.copyOf(files);
  }
}
