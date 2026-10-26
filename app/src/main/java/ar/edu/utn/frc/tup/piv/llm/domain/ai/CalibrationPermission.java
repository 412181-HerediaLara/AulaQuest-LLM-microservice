package ar.edu.utn.frc.tup.piv.llm.domain.ai;

/**
 * Resultado de consultar a Cursos si una cohorte puede gastar IA en calibración.
 * Distingue el rechazo explícito de la imposibilidad de verificar el permiso:
 * ante la duda nunca se habilita gasto.
 */
public enum CalibrationPermission {
  /** La cohorte tiene IA habilitada o un pedido de IA vigente. */
  ALLOWED,
  /** Cursos respondió que la cohorte no tiene permiso de calibración. */
  DENIED,
  /** Cursos no conoce la cohorte. */
  NOT_FOUND,
  /** No se pudo confirmar el permiso (error, timeout o respuesta incompleta). */
  UNAVAILABLE
}
