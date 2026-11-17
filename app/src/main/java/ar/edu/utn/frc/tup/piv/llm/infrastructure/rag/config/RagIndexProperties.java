package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag.config;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIndexMode;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Propiedades del indexado del material (LLM-EP09-H10, tarea T3).
 *
 * @param mode modalidad de indexado ({@code vectors}, {@code lexical} o
 *     {@code both}); por defecto {@code both}
 * @param lexical configuración del motor léxico */
@ConfigurationProperties(prefix = "llm.rag.index")
public record RagIndexProperties(String mode, Lexical lexical) {

  /** Motor léxico por defecto: FTS nativo de PostgreSQL. */
  private static final String DEFAULT_MOTOR = "postgres-fts";

  /** Configuración del motor léxico.
   * @param motor motor léxico seleccionado (hoy solo {@code postgres-fts})
   * @param byLanguage si el material se indexa en el idioma que declara
   *     (registro 2026-11-17); apagado por defecto: todo en español */
  public record Lexical(String motor, boolean byLanguage) {

    /** Compatibilidad: solo el motor, con el índice en español.
     * @param motorParam motor léxico seleccionado */
    public Lexical(String motorParam) {
      this(motorParam, false);
    }
  }

  /** Aplica los valores por defecto y valida la modalidad configurada. */
  public RagIndexProperties {
    if (mode == null || mode.isBlank()) {
      mode = "both";
    }
    if (lexical == null || lexical.motor() == null || lexical.motor().isBlank()) {
      lexical = new Lexical(DEFAULT_MOTOR, lexical != null && lexical.byLanguage());
    }
    // Falla temprano ante un valor inválido en vez de arrancar con una
    // modalidad
    // silenciosamente distinta a la pedida.
    RagIndexMode.from(mode);
  }

  /** @return la modalidad de indexado resuelta */
  public RagIndexMode resolvedMode() {
    return RagIndexMode.from(mode);
  }

  /** @return si el material se indexa en el idioma que declara */
  public boolean lexicalByLanguage() {
    return lexical.byLanguage();
  }

  /** @return el motor léxico configurado */
  public String motor() {
    return lexical.motor();
  }
}
