package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/** Estado de frontera compartido con el worker; UNKNOWN preserva adapters legacy. */
public final class ProviderDispatchScope {
  /** Frontera del intento actual, sin secretos. */
  private static final ThreadLocal<AtomicReference<Stage>> ACTIVE = new ThreadLocal<>();

  private ProviderDispatchScope() { }

  /** Etapas comprobadas, no equivalentes a recepción HTTP por el proveedor. */
  public enum Stage {
    /** Adapter legacy sin instrumentación. */
    UNKNOWN,
    /** Resolución de secreto o validación previa a entrar al adapter. */
    PREPARING,
    /** Se entró al adapter; puede existir exposición física. */
    ENTERED
  }

  /** Cada retry recibe su propio estado: un worker tardío no afecta al siguiente. */
  public static final class Attempt {
    /** Estado del intento más reciente, no compartido con retries anteriores. */
    private volatile AtomicReference<Stage> current = new AtomicReference<>(Stage.UNKNOWN);

    /** @return estado nuevo que se capturará en el worker */
    public AtomicReference<Stage> start() {
      current = new AtomicReference<>(Stage.UNKNOWN);
      return current;
    }

    /** @return fallo o timeout comprobado anterior al adapter */
    public boolean preparing() {
      return current.get() == Stage.PREPARING;
    }
  }

  /** @param stage etapa comprobada por la frontera */
  public static void mark(Stage stage) {
    if (ACTIVE.get() != null) {
      ACTIVE.get().set(stage);
    }
  }

  /** @param <T> resultado
   * @param state estado compartido
   * @param body trabajo
   * @return resultado restaurando el hilo reutilizable */
  public static <T> T with(AtomicReference<Stage> state, Supplier<T> body) {
    var previous = ACTIVE.get();
    if (state == null) {
      ACTIVE.remove();
    } else {
      ACTIVE.set(state);
    }
    try {
      return body.get();
    } finally {
      if (previous == null) {
        ACTIVE.remove();
      } else {
        ACTIVE.set(previous);
      }
    }
  }

  /** @param <T> resultado
   * @param body trabajo del worker
   * @return captura explícita sin herencia de hilos */
  public static <T> Supplier<T> propagate(Supplier<T> body) {
    var captured = ACTIVE.get();
    return () -> with(captured, body);
  }
}
