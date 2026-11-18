package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.application.service.ProposedCaseScorer;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ScoreMedian;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ProposedGoldenCase;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Supplier;

// Ensayo del evaluador sobre un caso generado: una sola llamada o varias en
// paralelo (como las repeticiones de la calibración) y su mediana por
// dimensión. Una repetición que falla no invalida las otras; con menos de la
// mitad válida el ensayo falla con la excepción de la primera que cayó, igual
// que con una sola repetición.
/** Ensayo de un caso con una o varias repeticiones en paralelo. */
final class ParallelRehearsal {
  /** Divisor para comparar contra la mitad de las repeticiones. */
  private static final int HALF = 2;
  /** Una sola repetición: sin hilos. */
  private static final int SINGLE = 1;

  /** Evaluador del curso. */
  private final ProposedCaseScorer scorer;
  /** Repeticiones por caso, de 1 a 5. */
  private final int repetitions;

  /** @param scorerParam evaluador que puntúa cada repetición
   * @param repetitionsParam repeticiones por caso; con una no hay hilos */
  ParallelRehearsal(ProposedCaseScorer scorerParam, int repetitionsParam) {
    this.scorer = scorerParam;
    this.repetitions = repetitionsParam;
  }

  /** @param transcript conversación del caso
   * @param scoring con qué se ensaya
   * @return la nota de cada clave: la única o la mediana de las válidas */
  Map<String, Integer> run(List<ProposedGoldenCase.Turn> transcript, GoldenCaseDrafter.Scoring scoring) {
    if (repetitions <= SINGLE) {
      return once(transcript, scoring);
    }
    try (ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor()) {
      return medianOf(collect(submitAll(workers, transcript, scoring)));
    }
  }

  private Map<String, Integer> once(List<ProposedGoldenCase.Turn> transcript, GoldenCaseDrafter.Scoring scoring) {
    return scorer.score(scoring.dimensions(), scoring.challengeStatement(), transcript, scoring.teacherPrompt());
  }

  private List<Future<Map<String, Integer>>> submitAll(ExecutorService workers,
      List<ProposedGoldenCase.Turn> transcript, GoldenCaseDrafter.Scoring scoring) {
    List<Future<Map<String, Integer>>> futures = new ArrayList<>(repetitions);
    for (int repetition = 0; repetition < repetitions; repetition++) {
      futures.add(workers.submit(taskOf(transcript, scoring)::get));
    }
    return futures;
  }

  // El contexto del hilo (atribución, organización, trazas) viaja a cada repetición.
  private Supplier<Map<String, Integer>> taskOf(List<ProposedGoldenCase.Turn> transcript,
      GoldenCaseDrafter.Scoring scoring) {
    return AiCallScope.propagate(() -> once(transcript, scoring));
  }

  private static Outcome collect(List<Future<Map<String, Integer>>> futures) {
    List<Map<String, Integer>> valid = new ArrayList<>();
    RuntimeException firstFailure = null;
    for (Future<Map<String, Integer>> future : futures) {
      try {
        valid.add(future.get());
      } catch (ExecutionException failed) {
        firstFailure = firstFailure == null ? runtimeOf(failed.getCause()) : firstFailure;
      } catch (InterruptedException interrupted) {
        futures.forEach(pending -> pending.cancel(true));
        Thread.currentThread().interrupt();
        throw new IllegalStateException("El ensayo se interrumpió", interrupted);
      }
    }
    return new Outcome(valid, firstFailure);
  }

  private static RuntimeException runtimeOf(Throwable cause) {
    return cause instanceof RuntimeException runtime ? runtime
        : new IllegalStateException("Falló una repetición del ensayo", cause);
  }

  private Map<String, Integer> medianOf(Outcome outcome) {
    if (outcome.valid().size() * HALF < repetitions) {
      throw outcome.firstFailure();
    }
    return ScoreMedian.of(outcome.valid());
  }

  // Las repeticiones que sirvieron y la primera excepción de las que no.
  private record Outcome(List<Map<String, Integer>> valid, RuntimeException firstFailure) { }
}
