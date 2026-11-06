package ar.edu.utn.frc.tup.piv.llm.provider.spi;

/** Clasifica fallos de proveedor sin definir acciones de resiliencia. */
public enum ProviderFailureCategory {
  /** Solicitud rechazada mediante una señal estructurada del proveedor. */
  INVALID_REQUEST,
  /** Configuración local inválida comprobada antes de invocar. */
  INVALID_CONFIGURATION,
  /** Acceso rechazado, sin inferir credenciales, permisos o políticas concretas. */
  ACCESS_DENIED,
  /** Recurso ausente, sin asumir que ese recurso sea el modelo. */
  RESOURCE_NOT_FOUND,
  /** The request is larger than the deployment accepts (HTTP 413 or an explicit
   * context-length code). Deterministic for the same bytes on the same
   * deployment: it must never be retried there, only trimmed or routed. */
  REQUEST_TOO_LARGE,
  /** Límite informado, sin distinguir cuota de rate limit temporal. */
  CAPACITY_LIMITED,
  /** Timeout informado por HTTP o por el transporte del proveedor. */
  TIMEOUT,
  /** Fallo de comunicación comprobado mediante causas tipadas. */
  TRANSPORT_FAILURE,
  /** Fallo de procesamiento del proveedor señalado explícitamente. */
  PROVIDER_FAILURE,
  /** Información insuficiente para identificar una categoría más precisa. */
  UNKNOWN
}
