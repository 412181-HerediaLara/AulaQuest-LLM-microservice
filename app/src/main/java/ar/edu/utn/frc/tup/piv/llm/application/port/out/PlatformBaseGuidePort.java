package ar.edu.utn.frc.tup.piv.llm.application.port.out;

/** La versión de plataforma de la guía base del evaluador: la semilla de la que
 * parte cada organización mientras no tenga versiones propias. */
public interface PlatformBaseGuidePort {
  /** @return el texto de la guía de plataforma */
  String text();
}
