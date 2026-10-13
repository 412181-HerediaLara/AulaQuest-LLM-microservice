package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.UntrustedTextScreen;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Valida el pedido contra los límites configurados y junta las violaciones. */
public final class GenerationRequestValidator {

  /** Suma que deben dar los porcentajes. */
  private static final int FULL_PERCENT = 100;

  /** Motivo general cuando el tema de foco trae texto no permitido. Nunca repite
   * el texto recibido. */
  public static final String FOCUS_TOPIC_NOT_ALLOWED =
      "El tema de foco contiene texto no permitido";

  /** Motivo general cuando las indicaciones traen texto no permitido. Nunca
   * repite el texto recibido. */
  public static final String INSTRUCTIONS_NOT_ALLOWED =
      "Las indicaciones contienen texto no permitido";

  /** Límites del pedido. */
  private final GeneratorLimits.RequestLimits limits;

  /** Filtro del texto libre del docente (dominio sin Spring). */
  private final UntrustedTextScreen screen;

  /** @param limitsParam límites configurados del generador */
  public GenerationRequestValidator(GeneratorLimits limitsParam) {
    this.limits = limitsParam.request();
    this.screen = new UntrustedTextScreen();
  }

  /**
   * Valida cantidad y proporciones por tipo y dificultad.
   *
   * @param request parámetros del reparto
   */
  public void validatePlan(PlanRequest request) {
    List<String> violations = new ArrayList<>();
    if (request.total() < 1 || request.total() > limits.maxQuestions()) {
      violations.add(
          "La cantidad de preguntas debe estar entre 1 y " + limits.maxQuestions());
    }
    checkPercents(request.typePercent(), "Los porcentajes por tipo", violations);
    checkPercents(
        request.difficultyPercent(), "Los porcentajes por dificultad", violations);
    failIfAny(violations);
  }

  /**
   * Valida documentos, rangos de páginas y largo del tema de foco.
   *
   * @param scope material elegido
   */
  public void validateScope(MaterialScope scope) {
    List<String> violations = new ArrayList<>();
    List<DocumentRange> documents = scope.documents();
    if (documents.isEmpty() || documents.size() > limits.maxDocuments()) {
      violations.add("Se deben elegir entre 1 y " + limits.maxDocuments() + " documentos");
    }
    Set<UUID> seen = new HashSet<>();
    for (DocumentRange range : documents) {
      if (range.documentId() == null) {
        violations.add("El identificador del documento es obligatorio");
      } else if (!seen.add(range.documentId())) {
        violations.add("Cada documento debe indicarse una sola vez");
      }
      checkPages(range, violations);
    }
    String focus = scope.focusTopic();
    if (focus != null && focus.length() > limits.maxFocusTopicChars()) {
      violations.add(
          "El tema de foco no puede superar los " + limits.maxFocusTopicChars() + " caracteres");
    }
    if (screen.rejectionReason(focus).isPresent()) {
      violations.add(FOCUS_TOPIC_NOT_ALLOWED);
    }
    failIfAny(violations);
  }

  /**
   * Valida el largo y el texto no permitido de las indicaciones libres del
   * docente.
   *
   * @param instructions indicaciones, posiblemente null
   */
  public void validateInstructions(String instructions) {
    List<String> violations = new ArrayList<>();
    if (instructions != null && instructions.length() > limits.maxInstructionsChars()) {
      violations.add(
          "Las indicaciones no pueden superar los "
              + limits.maxInstructionsChars()
              + " caracteres");
    }
    if (screen.rejectionReason(instructions).isPresent()) {
      violations.add(INSTRUCTIONS_NOT_ALLOWED);
    }
    failIfAny(violations);
  }

  private static void checkPages(DocumentRange range, List<String> violations) {
    Integer from = range.pageFrom();
    Integer to = range.pageTo();
    if (from != null && from < 1 || to != null && to < 1) {
      violations.add("Las páginas se numeran desde 1");
    } else if (from != null && to != null && from > to) {
      violations.add("El rango de páginas es inválido: empieza después de terminar");
    }
  }

  private static <E> void checkPercents(
      Map<E, Integer> percents, String label, List<String> violations) {
    boolean outOfRange = percents.values().stream().anyMatch(p -> p < 0 || p > FULL_PERCENT);
    int sum = percents.values().stream().mapToInt(Integer::intValue).sum();
    if (outOfRange || sum != FULL_PERCENT) {
      violations.add(label + " deben ser enteros entre 0 y 100 y sumar 100");
    }
  }

  private static void failIfAny(List<String> violations) {
    if (!violations.isEmpty()) {
      throw new InvalidGenerationRequestException(violations);
    }
  }
}
