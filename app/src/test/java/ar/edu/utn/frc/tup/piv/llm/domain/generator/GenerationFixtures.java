package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Pedidos de generación de prueba, compartidos por las pruebas del pedido y del trabajo. */
public final class GenerationFixtures {

  /** Semilla fija de los pedidos de prueba. */
  public static final long SEED = 42L;

  private GenerationFixtures() { }

  /** Pedido teórico de diez preguntas, dificultad media, sobre los documentos dados. */
  public static GenerationSpec spec(DocumentRange... documents) {
    return new GenerationSpec(
        GenerationKind.THEORY,
        new PlanRequest(
            10,
            Map.of(
                QuestionType.MULTIPLE_CHOICE, 60,
                QuestionType.TRUE_FALSE, 20,
                QuestionType.OPEN_ANSWER, 20),
            Map.of(Difficulty.MEDIUM, 100)),
        new MaterialScope(List.of(documents), "listas"),
        "Preguntas cortas",
        SEED);
  }

  /** Pedido guardado en el estado y con los intentos dados. */
  public static GenerationRequest request(GenerationStatus status, int attempts) {
    return new GenerationRequest(
        UUID.randomUUID(),
        UUID.randomUUID(),
        UUID.randomUUID(),
        spec(new DocumentRange(UUID.randomUUID(), 1, 2)),
        new GenerationRequest.State(
            status, attempts, null, Instant.parse("2026-10-02T10:00:00Z"), null, null),
        new GenerationRequest.Trace("req-1", "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01"));
  }
}
