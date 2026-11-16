package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

import java.util.List;

/** Resultado común de validar un bundle de cualquier versión admitida: los
 * errores que impiden usarlo, los avisos que no lo impiden y el bundle armado
 * si quedó válido.
 * @param errors errores con su ruta; vacío si el bundle es válido
 * @param warnings avisos con su ruta: campos ignorados, pesos normalizados,
 *     procedencia faltante
 * @param v1 bundle de esquema 1, o {@code null}
 * @param v2 bundle de esquema 2, o {@code null} */
public record BundleValidation(List<BundleViolation> errors, List<BundleViolation> warnings, RubricBundle v1,
    RubricBundleV2 v2) {

  /** Copia las listas de errores y avisos. */
  public BundleValidation {
    errors = List.copyOf(errors);
    warnings = List.copyOf(warnings);
  }

  /** @return si no hay errores y quedó armado un bundle */
  public boolean valid() {
    return errors.isEmpty() && (v1 != null || v2 != null);
  }
}
