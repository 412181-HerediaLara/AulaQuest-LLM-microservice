package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

/** Umbrales de severidad de un proveedor (EP-08, H03-02): parten el score en
 * BAJA/MEDIA/ALTA. Ambos se acotan a 0..1 y media no puede superar a alta.
 * @param media score desde el que la severidad es MEDIA
 * @param alta score desde el que la severidad es ALTA */
public record SeverityThresholds(double media, double alta) {

  /** Acota los umbrales y valida su orden. */
  public SeverityThresholds {
    media = Math.max(0.0, Math.min(1.0, media));
    alta = Math.max(0.0, Math.min(1.0, alta));
    if (media > alta) {
      throw new IllegalArgumentException(
          "El umbral media (" + media + ") no puede superar a alta (" + alta + ")");
    }
  }
}
