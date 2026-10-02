package ar.edu.utn.frc.tup.piv.llm.provider.onnx;

/** Configuración pública del proveedor local (sin secretos).
 * @param modelId identificador con el que se registra el deployment
 * @param queryPrefix prefijo para textos de consulta (vacio si no usa)
 * @param documentPrefix prefijo para textos indexados (vacio si no usa) */
record OnnxLocalSettings(String modelId, String queryPrefix, String documentPrefix) { }
