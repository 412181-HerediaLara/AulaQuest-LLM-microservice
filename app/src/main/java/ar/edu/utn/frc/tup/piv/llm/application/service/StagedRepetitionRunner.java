package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.scoring.StagedScoringDecision;
import ar.edu.utn.frc.tup.piv.llm.domain.scoring.StagedScoringDecision.Insufficient;
import ar.edu.utn.frc.tup.piv.llm.domain.scoring.StagedScoringDecision.NeedMore;
import ar.edu.utn.frc.tup.piv.llm.domain.scoring.StagedScoringRule;
import ar.edu.utn.frc.tup.piv.llm.domain.scoring.StagedScoringRule.Repetition;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.function.IntFunction;
import java.util.function.Predicate;
import java.util.function.Supplier;

/** Ejecuta {@link StagedScoringRule} (ver los comentarios de la clase). */
// Lanza la primera tanda de llamadas en paralelo (hilos virtuales, con un
// tope de simultaneidad) y, si la regla lo pide, la tanda que falta. Sirve
// para la calibración y para el evaluador porque la llamada llega como
// función: el runner no sabe qué se invoca, solo si resultó una repetición
// válida. Cada llamada recibe su número desde 0 (la semilla es la base más
// ese número) y los resultados quedan siempre en orden de número.
public final class StagedRepetitionRunner implements AutoCloseable {
  /** Hilos virtuales de las llamadas; se cortan con {@link #close()}. */
  private final ExecutorService workers = Executors.newThreadPerTaskExecutor(
      Thread.ofVirtual().name("staged-repetition-", 0).factory());
  /** Simultaneidad mínima. */
  private static final int MIN_CONCURRENCY = 1;
  /** Llamadas que corren a la vez; 1 las hace en serie, en el hilo que llama. */
  private final int concurrency;
  /** Fallas que cortan todo en vez de contar como repetición inválida. */
  private final Predicate<RuntimeException> fatal;

  /** @param concurrencyParam llamadas simultáneas, de 1 en adelante
   * @param fatalParam fallas que cortan todo y cancelan las pendientes */
  public StagedRepetitionRunner(int concurrencyParam, Predicate<RuntimeException> fatalParam) {
    if (concurrencyParam < MIN_CONCURRENCY) {
      throw new IllegalArgumentException("concurrency debe ser al menos 1");
    }
    this.concurrency = concurrencyParam;
    this.fatal = fatalParam;
  }

  /** Resultado de una llamada.
   * @param value lo que devolvió la llamada, o nulo si falló
   * @param repetition repetición válida de la respuesta, o nulo si falló o
   *     la respuesta no sirvió
   * @param failure la excepción de la llamada, o nulo si respondió
   * @param <R> tipo del valor */
  public record Call<R>(R value, Repetition repetition, RuntimeException failure) {

    /** @param value respuesta
     * @param repetition repetición válida que contiene
     * @param <R> tipo del valor
     * @return llamada con respuesta válida */
    public static <R> Call<R> valid(R value, Repetition repetition) {
      return new Call<>(value, repetition, null);
    }

    /** @param value respuesta que no sirvió (formato inválido)
     * @param <R> tipo del valor
     * @return llamada que respondió algo inutilizable */
    public static <R> Call<R> invalid(R value) {
      return new Call<>(value, null, null);
    }

    /** @param failure excepción de la llamada
     * @param <R> tipo del valor
     * @return llamada fallida */
    public static <R> Call<R> failed(RuntimeException failure) {
      return new Call<>(null, null, failure);
    }
  }

  /** Lo que pasó en una ejecución completa.
   * @param calls las llamadas hechas, en orden de número
   * @param decision decisión final; {@link Insufficient} si una falla cortó
   * @param fatalFailure la falla que cortó la ejecución, o nulo
   * @param <R> tipo del valor de cada llamada */
  public record Execution<R>(List<Call<R>> calls, StagedScoringDecision decision, RuntimeException fatalFailure) {
    /** Copia defensiva. */
    public Execution {
      calls = List.copyOf(calls);
    }

    /** @return las repeticiones válidas, en orden */
    public List<Repetition> validRepetitions() {
      return calls.stream().map(Call::repetition).filter(java.util.Objects::nonNull).toList();
    }
  }

  /** Ejecuta la regla hasta que decide.
   * @param rule regla escalonada
   * @param invoker hace la llamada de ese número (desde 0) y la clasifica;
   *     si lanza una excepción, la llamada cuenta como fallida
   * @param <R> tipo del valor de cada llamada
   * @return las llamadas y la decisión */
  public <R> Execution<R> run(StagedScoringRule rule, IntFunction<Call<R>> invoker) {
    Semaphore permits = new Semaphore(concurrency);
    List<Call<R>> calls = new ArrayList<>();
    StagedScoringDecision decision = rule.decide(List.of(), 0);
    RuntimeException cut = null;
    while (cut == null && decision instanceof NeedMore more) {
      List<Call<R>> wave = wave(calls.size(), more.calls(), invoker, permits);
      calls.addAll(wave);
      cut = firstFatal(wave);
      if (cut == null) {
        decision = rule.decide(validOf(calls), calls.size());
      }
    }
    if (cut != null) {
      decision = new Insufficient(validOf(calls).size());
    }
    return new Execution<>(calls, decision, cut);
  }

  /** Corta las llamadas que sigan en vuelo y libera los hilos. */
  @Override
  public void close() {
    workers.shutdownNow();
  }

  private <R> List<Call<R>> wave(int first, int count, IntFunction<Call<R>> invoker, Semaphore permits) {
    return concurrency <= 1 || count <= 1 ? serial(first, count, invoker) : parallel(first, count, invoker, permits);
  }

  private <R> List<Call<R>> serial(int first, int count, IntFunction<Call<R>> invoker) {
    List<Call<R>> wave = new ArrayList<>(count);
    for (int number = first; number < first + count; number++) {
      Call<R> call = attempt(number, invoker);
      wave.add(call);
      if (isFatal(call)) {
        break;
      }
    }
    return wave;
  }

  private <R> List<Call<R>> parallel(int first, int count, IntFunction<Call<R>> invoker, Semaphore permits) {
    List<Future<Call<R>>> futures = new ArrayList<>(count);
    for (int number = first; number < first + count; number++) {
      int current = number;
      // El contexto del hilo que llama (atribución, organización, trazas,
      // correlación física) se copia acá y se limpia al terminar la tarea.
      futures.add(submit(AiCallScope.propagate(() -> attempt(current, invoker)), permits));
    }
    List<Call<R>> wave = new ArrayList<>(count);
    for (Future<Call<R>> future : futures) {
      Call<R> call = await(future, futures);
      wave.add(call);
      if (isFatal(call)) {
        futures.forEach(pending -> pending.cancel(true));
        break;
      }
    }
    return wave;
  }

  private <R> Future<Call<R>> submit(Supplier<Call<R>> task, Semaphore permits) {
    return workers.submit(() -> {
      permits.acquire();
      try {
        return task.get();
      } finally {
        permits.release();
      }
    });
  }

  private <R> Call<R> attempt(int number, IntFunction<Call<R>> invoker) {
    try {
      return invoker.apply(number);
    } catch (RuntimeException failure) {
      return Call.failed(failure);
    }
  }

  private static <R> Call<R> await(Future<Call<R>> future, List<Future<Call<R>>> all) {
    try {
      return future.get();
    } catch (InterruptedException interrupted) {
      all.forEach(pending -> pending.cancel(true));
      Thread.currentThread().interrupt();
      throw new IllegalStateException("La ejecución se interrumpió mientras esperaba las repeticiones", interrupted);
    } catch (ExecutionException failed) {
      return Call.failed(new IllegalStateException("Falló una repetición", failed.getCause()));
    }
  }

  private boolean isFatal(Call<?> call) {
    return call.failure() != null && fatal.test(call.failure());
  }

  private <R> RuntimeException firstFatal(List<Call<R>> wave) {
    return wave.stream().filter(this::isFatal).map(Call::failure).findFirst().orElse(null);
  }

  private static <R> List<Repetition> validOf(List<Call<R>> calls) {
    return calls.stream().map(Call::repetition).filter(java.util.Objects::nonNull).toList();
  }
}
