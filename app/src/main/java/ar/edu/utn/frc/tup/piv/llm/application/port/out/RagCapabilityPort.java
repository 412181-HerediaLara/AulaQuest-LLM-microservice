package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagUnavailableException;
import java.util.Locale;

/** Disponibilidad de la búsqueda vectorial (RAG) en esta instancia. Depende de
 * la base (extensión pgvector y columna de embeddings) y de
 * {@code llm.rag.enabled}; sin ella el servicio arranca igual, con RAG
 * degradado de forma explícita. */
public interface RagCapabilityPort {

  /** @return {@code true} si la búsqueda vectorial puede usarse */
  boolean enabled();

  /** @return motivo legible del estado actual (vacío si está habilitado) */
  String reason();

  /** @return modo configurado en {@code llm.rag.enabled} */
  Mode mode();

  /** Corta el flujo antes de gastar embeddings o escribir datos cuando RAG está
   * deshabilitado.
   * @throws RagUnavailableException si RAG no está disponible */
  default void requireEnabled() {
    if (!enabled()) {
      throw new RagUnavailableException(reason());
    }
  }

  /** @return disponibilidad fija habilitada, para construir servicios en tests
   *     sin base de datos */
  static RagCapabilityPort alwaysEnabled() {
    return new RagCapabilityPort() {
      @Override
      public boolean enabled() {
        return true;
      }

      @Override
      public String reason() {
        return "";
      }

      @Override
      public Mode mode() {
        return Mode.TRUE;
      }
    };
  }

  /** Valor de {@code llm.rag.enabled}: autodetectar según la base, exigir RAG o
   * apagarlo. */
  enum Mode {
    /** Habilitado si la base tiene pgvector y la columna de embeddings. */
    AUTO,
    /** Exigido: si la base no lo soporta, el servicio no arranca. */
    TRUE,
    /** Deshabilitado aunque la base tenga pgvector. */
    FALSE;

    /** @param value valor configurado ({@code auto}, {@code true} o
     *     {@code false}, sin distinguir mayúsculas)
     * @return el modo correspondiente
     * @throws IllegalArgumentException si el valor no es uno de los tres */
    public static Mode parse(String value) {
      String normalized = value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
      for (Mode mode : values()) {
        if (mode.name().equals(normalized)) {
          return mode;
        }
      }
      throw new IllegalArgumentException(
          "llm.rag.enabled admite auto, true o false; se recibió '" + value + "'");
    }
  }
}
