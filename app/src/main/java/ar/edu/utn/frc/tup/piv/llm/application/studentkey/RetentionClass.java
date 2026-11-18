package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import java.util.Locale;

/** Cómo retiene el proveedor lo que se le envía con la key del alumno. Lo
 * declara el ADMIN por modelo; el valor por defecto se deriva del host. Define
 * en qué niveles del asistente se puede usar la key del alumno. */
public enum RetentionClass {
  /** El servidor fuerza que el proveedor no guarde el intercambio (OpenAI con
   * {@code store:false}). */
  FORCED_NO_STORE,
  /** El proveedor guarda, pero el dueño de la key no puede ver el contenido. */
  NOT_VISIBLE_TO_OWNER,
  /** El proveedor guarda y el dueño de la key podría ver el contenido. */
  OWNER_VISIBLE_POSSIBLE,
  /** No se confirmó cómo retiene el proveedor. Es el valor por defecto de todo
   * host que no esté documentado. */
  UNKNOWN;

  /** Host de OpenAI, el único donde {@code store:false} está documentado. */
  public static final String OPENAI_HOST = "api.openai.com";

  /** @param providerKey protocolo del despliegue
   * @param baseUrl URL base del despliegue, o {@code null}
   * @return la clase por defecto: OpenAI oficial es {@link #FORCED_NO_STORE}; el
   *     resto, {@link #UNKNOWN} */
  public static RetentionClass defaultFor(String providerKey, String baseUrl) {
    boolean openai = "openai-compatible".equals(providerKey) && OPENAI_HOST.equals(ByokProviderId.host(baseUrl));
    // La integración con Codex siempre manda store:false.
    boolean codex = ByokProviderId.CHATGPT_CODEX.equals(providerKey);
    return openai || codex ? FORCED_NO_STORE : UNKNOWN;
  }

  /** @param value nombre recibido, o {@code null}
   * @return la clase, o {@code null} si no vino
   * @throws IllegalArgumentException si no es una clase conocida */
  public static RetentionClass parse(String value) {
    if (value == null || value.isBlank()) {
      return null;
    }
    return valueOf(value.trim().toUpperCase(Locale.ROOT));
  }

  /** @param value nombre recibido
   * @return la clase, o vacío si no es una conocida */
  public static java.util.Optional<RetentionClass> find(String value) {
    return java.util.Arrays.stream(values()).filter(candidate -> candidate.name().equalsIgnoreCase(value.trim()))
        .findFirst();
  }

  /** @return si el modelo puede atender ASISTIDO y AGENTE sin aceptación del ADMIN */
  public boolean allowsAssistedWithoutAcceptance() {
    return this == FORCED_NO_STORE || this == NOT_VISIBLE_TO_OWNER;
  }

  /** @param other otra clase
   * @return la menos favorable de las dos */
  public RetentionClass worst(RetentionClass other) {
    return ordinal() >= other.ordinal() ? this : other;
  }
}
