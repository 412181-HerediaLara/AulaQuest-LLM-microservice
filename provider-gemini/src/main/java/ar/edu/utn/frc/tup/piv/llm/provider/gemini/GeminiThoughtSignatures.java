package ar.edu.utn.frc.tup.piv.llm.provider.gemini;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.LongSupplier;

/** Memoria acotada de las firmas de razonamiento ({@code thoughtSignature}) que
 * Gemini 3+ adjunta a cada {@code functionCall}. Gemini exige reenviarlas en el
 * historial; como el id de la llamada lo genera este adapter, la firma se guarda
 * bajo ese id. Es segura entre hilos y desaloja por tamaño (LRU) y por
 * antigüedad. Nunca se registra el contenido de una firma. */
final class GeminiThoughtSignatures {
  /** Valor de reemplazo que Google documenta para historiales sin firma
   * (reinicio del servicio, otra instancia, conversaciones previas). */
  static final String SKIP_VALIDATOR = "skip_thought_signature_validator";
  /** Máximo de firmas retenidas. */
  private static final int DEFAULT_MAX_ENTRIES = 10_000;
  /** Capacidad inicial del mapa. */
  private static final int INITIAL_CAPACITY = 16;
  /** Factor de carga del mapa. */
  private static final float LOAD_FACTOR = 0.75f;
  /** Vida máxima de una firma. */
  private static final Duration DEFAULT_TTL = Duration.ofHours(2);

  /** Firmas por id de llamada, en orden de acceso. */
  private final Map<String, Entry> entries;
  /** Vida máxima en nanosegundos. */
  private final long ttlNanos;
  /** Reloj monotónico en nanosegundos, sustituible en pruebas. */
  private final LongSupplier nanoClock;

  GeminiThoughtSignatures() {
    this(DEFAULT_MAX_ENTRIES, DEFAULT_TTL, System::nanoTime);
  }

  GeminiThoughtSignatures(int maxEntries, Duration ttl, LongSupplier clock) {
    this.ttlNanos = ttl.toNanos();
    this.nanoClock = clock;
    this.entries = new LinkedHashMap<>(INITIAL_CAPACITY, LOAD_FACTOR, true) {
      private static final long serialVersionUID = 1L;

      @Override
      protected boolean removeEldestEntry(Map.Entry<String, Entry> eldest) {
        return size() > maxEntries;
      }
    };
  }

  /** @param callId id de la llamada que generó este adapter
   * @param signature firma recibida, ignorada si es nula o vacía */
  void remember(String callId, String signature) {
    if (callId == null || signature == null || signature.isBlank()) {
      return;
    }
    synchronized (entries) {
      entries.put(callId, new Entry(signature, nanoClock.getAsLong()));
    }
  }

  /** @param callId id de la llamada
   * @return la firma vigente, o {@code null} si no se conoce o venció */
  String lookup(String callId) {
    if (callId == null) {
      return null;
    }
    synchronized (entries) {
      Entry entry = entries.get(callId);
      if (entry == null) {
        return null;
      }
      if (nanoClock.getAsLong() - entry.storedAt() >= ttlNanos) {
        entries.remove(callId);
        return null;
      }
      return entry.signature();
    }
  }

  /** @param callId id de la llamada
   * @return la firma guardada o, si no existe, el valor de reemplazo documentado */
  String lookupOrFallback(String callId) {
    String signature = lookup(callId);
    return signature == null ? SKIP_VALIDATOR : signature;
  }

  /** Firma con el instante en que se guardó.
   * @param signature firma de razonamiento
   * @param storedAt instante de guardado en nanosegundos */
  private record Entry(String signature, long storedAt) { }
}
