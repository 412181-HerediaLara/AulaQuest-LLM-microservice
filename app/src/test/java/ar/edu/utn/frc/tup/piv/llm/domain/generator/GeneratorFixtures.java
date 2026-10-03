package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

/** Datos de prueba compartidos por las pruebas del generador. */
public final class GeneratorFixtures {

  private GeneratorFixtures() { }

  /** Fragmento con texto de largo fijo para que los pesos por contenido sean iguales. */
  public static SourceFragment fragment(UUID documentId, String name, int page, int chunk) {
    return fragment(documentId, name, page, chunk, "Contenido %03d de %s".formatted(chunk, name));
  }

  /** Fragmento con un texto dado. */
  public static SourceFragment fragment(
      UUID documentId, String name, int page, int chunk, String text) {
    return new SourceFragment(UUID.randomUUID(), documentId, name, page, chunk, text);
  }

  /** {@code count} fragmentos con {@code perPage} fragmentos por página, desde la página 1. */
  public static List<SourceFragment> fragments(
      UUID documentId, String name, int count, int perPage) {
    return IntStream.range(0, count)
        .mapToObj(index -> fragment(documentId, name, index / perPage + 1, index))
        .toList();
  }

  /** Plan con {@code size} lugares idénticos. */
  public static ExamPlan plan(int size) {
    return new ExamPlan(
        Collections.nCopies(size, new PlanSlot(QuestionType.MULTIPLE_CHOICE, Difficulty.MEDIUM)));
  }
}
