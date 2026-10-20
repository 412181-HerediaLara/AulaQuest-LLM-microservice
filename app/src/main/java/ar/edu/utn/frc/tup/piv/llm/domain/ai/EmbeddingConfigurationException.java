package ar.edu.utn.frc.tup.piv.llm.domain.ai;

/** La función de embeddings está mal configurada: no tiene modelo asignado,
 * está deshabilitada o su deployment ya no existe. Es un fallo permanente:
 * reintentar la ingesta no lo corrige, hay que ajustar la configuración. */
public class EmbeddingConfigurationException extends IllegalStateException {
  private static final long serialVersionUID = 1L;

  /** @param message detalle de la configuración inválida */
  public EmbeddingConfigurationException(String message) {
    super(message);
  }
}
