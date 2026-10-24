package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** Modo de validación de la estructura de un repositorio.
 * {@code STRICT} exige la convención completa; {@code LEGACY} solo aplica las
 * reglas de seguridad e integridad para repositorios que ya están en uso. */
public enum StructureMode {
  /** Convención obligatoria: prefijo numérico, kebab-case y unidad real. */
  STRICT,
  /** Compatibilidad explícita para repositorios existentes. */
  LEGACY
}
