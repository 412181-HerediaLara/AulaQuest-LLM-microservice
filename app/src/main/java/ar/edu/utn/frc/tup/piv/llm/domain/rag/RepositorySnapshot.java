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
    List<RepositoryFile> files) { }
