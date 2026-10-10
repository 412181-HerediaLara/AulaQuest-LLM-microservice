package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.Supplier;

/**
 * Alcance de corta vida para preservar metadata de uso al cruzar APIs legacy.
 * El contexto se copia al {@code GatewayExecutor.Spec} antes de crear tareas
 * asíncronas, por lo que nunca se usa como almacenamiento ni como estado global
 * de la invocación del proveedor.
 */
public final class InvocationUsageContextScope {
  /** Pila por hilo para soportar alcances contextuales anidados. */
  private static final ThreadLocal<Deque<InvocationUsageContext>> CONTEXTS =
      ThreadLocal.withInitial(ArrayDeque::new);

  private InvocationUsageContextScope() { }

  /**
   * Ejecuta una operación y restaura el contexto anterior al terminar.
   *
   * @param context metadata que acompaña la operación
   * @param operation operación síncrona a ejecutar
   * @param <T> tipo del resultado de la operación
   * @return resultado de {@code operation}
   */
  public static <T> T call(InvocationUsageContext context, Supplier<T> operation) {
    Deque<InvocationUsageContext> contexts = CONTEXTS.get();
    contexts.push(context == null ? InvocationUsageContext.empty() : context);
    try {
      return operation.get();
    } finally {
      contexts.pop();
      if (contexts.isEmpty()) {
        CONTEXTS.remove();
      }
    }
  }

  /** @return contexto activo o uno vacío fuera de una invocación contextual */
  public static InvocationUsageContext current() {
    InvocationUsageContext context = CONTEXTS.get().peek();
    return context == null ? InvocationUsageContext.empty() : context;
  }
}
