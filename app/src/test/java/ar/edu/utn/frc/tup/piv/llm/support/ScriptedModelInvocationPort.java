package ar.edu.utn.frc.tup.piv.llm.support;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/** Double determinista que consume una secuencia explícita de respuestas o fallos por invocación. */
public final class ScriptedModelInvocationPort implements ModelInvocationPort {
  /** Resultado programado para una invocación. */
  @FunctionalInterface
  public interface Step {
    ModelInvocationResult execute(ResolvedModelInvocation invocation);
  }

  private final Deque<Step> steps = new ArrayDeque<>();
  private final List<ResolvedModelInvocation> invocations = new ArrayList<>();

  /** Programa una respuesta exitosa. */
  public ScriptedModelInvocationPort thenReturn(String text) {
    steps.addLast(invocation -> new ModelInvocationResult(text, invocation.deployment().provider(),
        invocation.modelId()));
    return this;
  }

  /** Programa un fallo. */
  public ScriptedModelInvocationPort thenThrow(RuntimeException failure) {
    steps.addLast(invocation -> {
      throw failure;
    });
    return this;
  }

  /** Programa el mismo fallo una cantidad exacta de veces. */
  public ScriptedModelInvocationPort thenFail(int times, RuntimeException failure) {
    if (times < 1) {
      throw new IllegalArgumentException("times debe ser mayor que cero");
    }
    for (int index = 0; index < times; index++) {
      thenThrow(failure);
    }
    return this;
  }

  @Override
  public ModelInvocationResult invoke(ResolvedModelInvocation invocation) {
    invocations.add(invocation);
    Step step = steps.pollFirst();
    if (step == null) {
      throw new IllegalStateException("No hay paso programado para la invocación");
    }
    return step.execute(invocation);
  }

  /** @return invocaciones consumidas, en orden. */
  public List<ResolvedModelInvocation> invocations() {
    return List.copyOf(invocations);
  }

  /** @return pasos pendientes, útil para asegurar que no se usó un respaldo. */
  public int pendingSteps() {
    return steps.size();
  }

  @Override
  public String provider() {
    return "scripted";
  }

  @Override
  public String model() {
    return "scripted";
  }
}
