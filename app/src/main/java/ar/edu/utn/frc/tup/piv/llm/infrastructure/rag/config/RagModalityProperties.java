package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag.config;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagModality;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Propiedades de la modalidad de recuperación del chat RAG (LLM-EP09-H10,
 * tarea T9).
 * @param mode modalidad por defecto ({@code con-ia} o {@code sin-ia}); por
 *     defecto {@code con-ia}
 * @param fallbackEnabled si el camino CON IA degrada a SIN IA ante un fallo del
 *     proveedor (cuota, red, breaker) */
@ConfigurationProperties(prefix = "llm.rag.modality")
public record RagModalityProperties(String mode, Boolean fallbackEnabled) {

  /** Modalidad por defecto cuando no hay configuración. */
  private static final String DEFAULT_MODE = "con-ia";

  /** Aplica los valores por defecto y valida la modalidad configurada. */
  public RagModalityProperties {
    if (mode == null || mode.isBlank()) {
      mode = DEFAULT_MODE;
    }
    // Falla temprano ante un valor inválido en vez de arrancar con otra
    // modalidad.
    RagModality.from(mode);
  }

  /** @return la modalidad de recuperación resuelta */
  public RagModality resolvedModality() {
    return RagModality.from(mode);
  }

  /** @return si el fallback CON IA → SIN IA está habilitado (default: sí) */
  public boolean fallbackEnabledOrDefault() {
    return fallbackEnabled == null || fallbackEnabled;
  }
}
