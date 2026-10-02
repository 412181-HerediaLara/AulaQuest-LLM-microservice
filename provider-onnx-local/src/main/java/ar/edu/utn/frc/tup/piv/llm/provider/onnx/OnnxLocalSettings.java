package ar.edu.utn.frc.tup.piv.llm.provider.onnx;

/** Configuración pública del proveedor local (sin secretos).
 * @param modelId identificador con el que se registra el deployment
 * @param queryPrefix prefijo para consultas (vacío si el modelo no lo usa)
 * @param documentPrefix prefijo para indexados (vacío si no lo usa) */
record OnnxLocalSettings(String modelId, String queryPrefix, String documentPrefix) { }
