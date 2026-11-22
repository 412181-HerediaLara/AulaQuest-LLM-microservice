package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.function.IntFunction;
import java.util.function.Supplier;

/** Evalúa los casos de una corrida a la vez, en hilos virtuales, con un tope
 * de casos simultáneos (`llm.calibration.parallel-cases`). */
final class ParallelCases {
  /** Casos que corren a la vez; 1 los evalúa en serie. */
  private final int limit;
  /** Hilos virtuales de los casos. */
  private final ExecutorService workers = Executors.newThreadPerTaskExecutor(
      Thread.ofVirtual().name("calibration-case-", 0).factory());

  ParallelCases(int limitParam) {
    this.limit = limitParam;
  }

  /** Resultados de los casos, pedidos por posición: la persistencia y el
   * progreso siguen el orden de los casos, no el de terminación.
   * @param <T> resultado de un caso */
  interface Results<T> {
    /** @param index posición del caso, desde 0
     * @return su resultado; relanza la excepción inesperada del caso */
    T await(int index);

    /** Corta los casos que siguen en vuelo o sin empezar. */
    void cancel();
  }

  /** Resultado de un caso o la excepción inesperada que lo cortó.
   * @param value resultado, o nulo si falló
   * @param failure excepción, o nulo si terminó
   * @param <T> resultado de un caso */
  private record Outcome<T>(T value, RuntimeException failure) { }

  /** Arranca la evaluación de {@code count} casos: con tope 1 cada uno corre
   * al pedirlo, en serie; con más, en hilos virtuales con el contexto de la corrida.
   * @param count cantidad de casos
   * @param evaluate evalúa el caso de esa posición
   * @param <T> resultado de un caso
   * @return resultados por posición */
  <T> Results<T> start(int count, IntFunction<T> evaluate) {
    if (limit <= 1 || count <= 1) {
      return new Results<>() {
        @Override
        public T await(int index) {
          return evaluate.apply(index);
        }

        @Override
        public void cancel() {
          // Nada en vuelo: cada caso corre al pedirlo.
        }
      };
    }
    Semaphore permits = new Semaphore(limit);
    List<Future<Outcome<T>>> futures = new ArrayList<>(count);
    for (int index = 0; index < count; index++) {
      int number = index;
      Supplier<Outcome<T>> task = AiCallScope.propagate(() -> outcomeOf(evaluate, number));
      futures.add(workers.submit(() -> {
        permits.acquire();
        try {
          return task.get();
        } finally {
          permits.release();
        }
      }));
    }
    return new Results<>() {
      @Override
      public T await(int index) {
        return awaited(futures.get(index), futures);
      }

      @Override
      public void cancel() {
        futures.forEach(pending -> pending.cancel(true));
      }
    };
  }

  private static <T> Outcome<T> outcomeOf(IntFunction<T> evaluate, int index) {
    try {
      return new Outcome<>(evaluate.apply(index), null);
    } catch (RuntimeException failure) {
      return new Outcome<>(null, failure);
    }
  }

  private static <T> T awaited(Future<Outcome<T>> future, List<Future<Outcome<T>>> all) {
    try {
      return unwrap(future.get());
    } catch (InterruptedException interrupted) {
      all.forEach(pending -> pending.cancel(true));
      Thread.currentThread().interrupt();
      throw new IllegalStateException("La corrida se interrumpió mientras evaluaba los casos", interrupted);
    } catch (ExecutionException failed) {
      throw new IllegalStateException("Falló la evaluación de un caso de calibración", failed);
    }
  }

  private static <T> T unwrap(Outcome<T> outcome) {
    if (outcome.failure() != null) {
      throw outcome.failure();
    }
    return outcome.value();
  }

  /** Corta los casos en vuelo y libera los hilos. */
  void close() {
    workers.shutdownNow();
  }
}
