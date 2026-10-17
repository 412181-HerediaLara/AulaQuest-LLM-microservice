package ar.edu.utn.frc.tup.piv.llm.domain;

import java.util.Optional;

/** Estado observable de la vigencia de una calibración. */
public enum CalibrationValidity {
  /** Calibración comprobada y vigente. */
  VALID,
  /** Aún no se pudo comprobar la vigencia. */
  VERIFICATION_PENDING,
  /** Una verificación comprobó que debe generarse una nueva calibración. */
  RECALIBRATION_REQUIRED,
  /** No hay proveedor evaluador disponible con calibración válida. */
  NO_CALIBRATED_PROVIDER_UNAVAILABLE,
  /** La calibración fue suspendida por una condición de seguridad. */
  SECURITY_SUSPENDED,
  /** No existe una calibración activa. */
  NO_ACTIVE;

  /** Sin metadata no se infiere recalibración.
   * @param observed resultado observado, si existe
   * @return el estado observado o {@link #VERIFICATION_PENDING}
   *     cuando falta metadata */
  public static CalibrationValidity fromMetadata(Optional<CalibrationValidity> observed) {
    return observed.orElse(VERIFICATION_PENDING);
  }

  /** Una activación automática requiere vigencia comprobada.
   * @return {@code true} únicamente para {@link #VALID} */
  public boolean permitsAutomaticActivation() {
    return this == VALID;
  }
}
