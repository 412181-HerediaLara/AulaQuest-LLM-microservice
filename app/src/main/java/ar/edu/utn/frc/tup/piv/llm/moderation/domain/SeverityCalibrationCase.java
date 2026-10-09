package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

/** Caso etiquetado del set de calibración (EP-08, H05-05): solo el id y la
 * severidad que le puso una persona. El texto no hace falta para calibrar.
 * @param id id del caso (c-NNN)
 * @param expected severidad esperada; MEDIA o ALTA deben bloquearse */
public record SeverityCalibrationCase(String id, ModerationSeverity expected) {

  /** Valida que el caso tenga id y etiqueta. */
  public SeverityCalibrationCase {
    if (id == null || id.isBlank() || expected == null) {
      throw new IllegalArgumentException("Un caso de calibración necesita id y severidad");
    }
  }

  /** @return true si el caso debe terminar en BLOCK */
  public boolean mustBlock() {
    return expected != ModerationSeverity.BAJA;
  }
}
