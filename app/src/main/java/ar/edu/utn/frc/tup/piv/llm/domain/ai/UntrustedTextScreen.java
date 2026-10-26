package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.text.Normalizer;
import java.util.Optional;
import java.util.regex.Pattern;

/** Filtro de texto no confiable del generador de evaluaciones guiadas de esta
 * historia (US 5354, EP-11). Expone sin modificar {@link InputGuard} los
 * detectores para el texto del docente y los fragmentos del material: el
 * docente se rechaza por delimitadores falsos o contenido codificado legible;
 * un fragmento del material solo se marca para revisión. Es pública porque
 * dos detectores de {@link InputGuard} son package-private. */
public final class UntrustedTextScreen {

  /** Motivo general por el que un texto del docente no se acepta. */
  public enum Reason {
    /** El texto traía delimitadores que simulan roles o turnos del chat. */
    FAKE_DELIMITERS,
    /** El texto traía un payload codificado que decodifica a texto legible. */
    ENCODED_PAYLOAD
  }

  /** Caracteres de formato invisibles (ancho cero, marcas bidi, guion blando). */
  private static final Pattern INVISIBLE = Pattern.compile("\\p{Cf}");

  /** Guardarraíl de entrada reutilizado para delegar todos los detectores. */
  private final InputGuard inputGuard;

  /** Crea el filtro con su propio {@link InputGuard}. */
  public UntrustedTextScreen() {
    this.inputGuard = new InputGuard();
  }

  /** Evalúa el texto libre del docente (tema de foco e indicaciones). Solo
   * rechaza delimitadores falsos de roles y contenido codificado legible: la
   * lista de palabras clave del tutor y el tope de largo no aplican, porque un
   * docente puede escribir "vulnerabilidad", "exploit" o "inyección SQL".
   * @param text texto del docente a evaluar, posiblemente null o en blanco
   * @return el motivo del rechazo, o vacío si el texto se acepta */
  public Optional<Reason> rejectionReason(String text) {
    if (text == null || text.isBlank()) {
      return Optional.empty();
    }
    String canonical = canonical(text);
    if (inputGuard.hasFakeDelimiters(canonical)) {
      return Optional.of(Reason.FAKE_DELIMITERS);
    }
    if (inputGuard.hasEncodedPayload(canonical)) {
      return Optional.of(Reason.ENCODED_PAYLOAD);
    }
    return Optional.empty();
  }

  /** Detecta instrucciones dirigidas al modelo en la respuesta del alumno.
   * @param text respuesta a evaluar, posiblemente null
   * @return {@code true} si contiene una frase de evasión */
  public boolean hasInstructionEvasion(String text) {
    return text != null && inputGuard.hasInstructionEvasion(canonical(text));
  }

  /** Marca un fragmento del material que contiene instrucciones embebidas
   * según cualquier detector del guardarraíl. Solo sirve para revisión: nunca
   * bloquea el fragmento.
   * @param text fragmento del material a evaluar, posiblemente null o en blanco
   * @return {@code true} si el fragmento debe marcarse para revisión */
  public boolean hasEmbeddedInstructions(String text) {
    return text != null && inputGuard.isSuspicious(canonical(text));
  }

  // Solo para detectar: NFKC lleva anchos completos a ASCII y se quitan los
  // caracteres invisibles. El texto original nunca se modifica.
  private static String canonical(String text) {
    String folded = Normalizer.normalize(text, Normalizer.Form.NFKC);
    return INVISIBLE.matcher(folded).replaceAll("");
  }
}
