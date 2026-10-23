package ar.edu.utn.frc.tup.piv.llm.provider.spi;

/** Claves de proveedor instaladas que el servicio necesita reconocer por
 * contrato (p. ej. para decidir si una llamada es en proceso y sin costo).
 * El adaptador del proveedor y la aplicación comparten la misma constante para
 * que un cambio de clave no deshabilite la regla en silencio. */
public final class ProviderKeys {

  /** Embeddings en proceso del módulo {@code provider-onnx-local} (ADR-023). */
  public static final String ONNX_LOCAL = "onnx-local";

  private ProviderKeys() { }
}
