package ar.edu.utn.frc.tup.piv.llm.provider.onnx;

/** Configuración pública del proveedor local (sin secretos).
 * @param modelId identificador con el que se registra el deployment
 * @param queryPrefix prefijo de consultas (vacío si no se usa)
 * @param documentPrefix prefijo de textos indexados (vacío si no se usa) */
record OnnxLocalSettings(String modelId, String queryPrefix, String documentPrefix) { }
