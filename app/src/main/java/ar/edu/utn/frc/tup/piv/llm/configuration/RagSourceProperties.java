package ar.edu.utn.frc.tup.piv.llm.configuration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Orígenes de material aceptados además de FILE (contrato v1.4.0).
 * @param linkEnabled {@code true} para consumir LINK
 * @param videoEnabled {@code true} para consumir VIDEO (link de YouTube)
 * @param repositoryEnabled {@code true} para consumir REPOSITORY (GitHub) */
@ConfigurationProperties(prefix = "llm.rag.sources")
public record RagSourceProperties(
    boolean linkEnabled, boolean videoEnabled, boolean repositoryEnabled) {

  /** Compatibilidad con la configuración previa a REPOSITORY.
   * @param linkEnabledParam {@code true} para consumir LINK
   * @param videoEnabledParam {@code true} para consumir VIDEO */
  public RagSourceProperties(boolean linkEnabledParam, boolean videoEnabledParam) {
    this(linkEnabledParam, videoEnabledParam, false);
  }
}
