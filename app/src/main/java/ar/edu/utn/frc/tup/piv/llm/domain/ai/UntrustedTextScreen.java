package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.util.Optional;

/** Filtro de texto no confiable para el generador de evaluaciones guiadas
 * (US 5354, EP-11): expone sin modificar {@link InputGuard} los detectores que
 * el generador necesita para el texto del docente y para los fragmentos del
 * material. Un texto del docente se rechaza por delimitadores falsos de roles
 * o por contenido codificado legible; un fragmento del material solo se marca
 * para revisión. Se separa en una clase pública porque
 * {@code hasFakeDelimiters} y {@code hasEncodedPayload} son package-private. */
public final class UntrustedTextScreen {

  /** Motivo general por el que un texto del docente no se acepta. */
  public enum Reason {
    /** El texto traía delimitadores que simulan roles o turnos del chat. */
    FAKE_DELIMITERS,
    /** El texto traía un payload codificado que decodifica a texto legible. */
    ENCODED_PAYLOAD
  }

  /** Guardarraíl de entrada reutilizado para delegar todos los detectores. */
  private final InputGuard inputGuard;

  /** Crea el filtro con su propio {@link InputGuard}. */
  public UntrustedTextScreen() {
    this.inputGuard = new InputGuard();
  }

  /** Evalúa el texto libre del docente (tema de foco e indicaciones). Solo
   * rechaza delimitadores falsos de roles y contenido codificado legible: no
   * aplica la lista de palabras clave del tutor ni el tope de largo, porque un
   * docente puede escribir legítimamente sobre "vulnerabilidad", "exploit" o
   * "inyección SQL".
   * @param text texto del docente a evaluar, posiblemente null o en blanco
   * @return el motivo del rechazo, o vacío si el texto se acepta */
  public Optional<Reason> rejectionReason(String text) {
    if (text == null || text.isBlank()) {
      return Optional.empty();
    }
    if (inputGuard.hasFakeDelimiters(text)) {
      return Optional.of(Reason.FAKE_DELIMITERS);
    }
    if (inputGuard.hasEncodedPayload(text)) {
      return Optional.of(Reason.ENCODED_PAYLOAD);
    }
    return Optional.empty();
  }

  /** Marca un fragmento del material que contiene instrucciones embebidas
   * según cualquier detector del guardarraíl. Solo sirve para revisión: nunca
   * bloquea el fragmento.
   * @param text fragmento del material a evaluar, posiblemente null o en blanco
   * @return {@code true} si el fragmento debe marcarse para revisión */
  public boolean hasEmbeddedInstructions(String text) {
    return inputGuard.isSuspicious(text);
  }
}
