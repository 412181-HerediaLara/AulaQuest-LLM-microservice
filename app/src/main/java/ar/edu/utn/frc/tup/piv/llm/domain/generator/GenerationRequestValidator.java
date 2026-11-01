package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.UntrustedTextScreen;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;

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

  /** Campo de la distribución. */
  private static final String FIELD_DISTRIBUTION = "distribution";
  /** Código de validación: valor fuera de rango. */
  private static final String VALIDATION_OUT_OF_RANGE = "VALIDATION_OUT_OF_RANGE";
  /** Código de validación: valor no permitido. */
  private static final String VALIDATION_INVALID_VALUE = "VALIDATION_INVALID_VALUE";
  /** Código de validación: campo obligatorio ausente. */
  private static final String VALIDATION_REQUIRED = "VALIDATION_REQUIRED";
  /** Código de validación: valor duplicado. */
  private static final String VALIDATION_DUPLICATE = "VALIDATION_DUPLICATE";
  /** Código de validación: valor demasiado largo. */
  private static final String VALIDATION_TOO_LONG = "VALIDATION_TOO_LONG";
  /** Campo del formulario con la lista de documentos. */
  private static final String FIELD_DOCUMENTS = "documents";
  /** Parámetro de rango: mínimo. */
  private static final String PARAM_MIN = "min";
  /** Parámetro de rango: máximo. */
  private static final String PARAM_MAX = "max";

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
    List<GenerationViolation> details = new ArrayList<>();
    if (request.total() < 1 || request.total() > limits.maxQuestions()) {
      violations.add(
          "La cantidad de preguntas debe estar entre 1 y " + limits.maxQuestions());
      details.add(
          new GenerationViolation(
              "questionCount",
              VALIDATION_OUT_OF_RANGE,
              Map.of(PARAM_MIN, 1, PARAM_MAX, limits.maxQuestions())));
    }
    if (request.distribution().isEmpty()) {
      checkPercents(request.typePercent(), "Los porcentajes por tipo", "typePercent",
          violations, details);
      checkPercents(
          request.difficultyPercent(), "Los porcentajes por dificultad", "difficultyPercent",
          violations, details);
    } else {
      checkDistribution(request, limits.maxQuestions(), violations, details);
    }
    failIfAny(violations, details);
  }

  /**
   * Valida documentos, rangos de páginas y largo del tema de foco.
   *
   * @param scope material elegido
   */
  public void validateScope(MaterialScope scope) {
    List<String> violations = new ArrayList<>();
    List<GenerationViolation> details = new ArrayList<>();
    List<DocumentRange> documents = scope.documents();
    if (documents.isEmpty() || documents.size() > limits.maxDocuments()) {
      violations.add("Se deben elegir entre 1 y " + limits.maxDocuments() + " documentos");
      details.add(
          new GenerationViolation(
              FIELD_DOCUMENTS,
              VALIDATION_OUT_OF_RANGE,
              Map.of(PARAM_MIN, 1, PARAM_MAX, limits.maxDocuments())));
    }
    Set<UUID> seen = new HashSet<>();
    for (DocumentRange range : documents) {
      if (range.documentId() == null) {
        violations.add("El identificador del documento es obligatorio");
        details.add(GenerationViolation.of(FIELD_DOCUMENTS, VALIDATION_REQUIRED));
      } else if (!seen.add(range.documentId())) {
        violations.add("Cada documento debe indicarse una sola vez");
        details.add(GenerationViolation.of(FIELD_DOCUMENTS, VALIDATION_DUPLICATE));
      }
      checkPages(range, violations, details);
    }
    String focus = scope.focusTopic();
    if (focus != null && focus.length() > limits.maxFocusTopicChars()) {
      violations.add(
          "El tema de foco no puede superar los " + limits.maxFocusTopicChars() + " caracteres");
      details.add(
          new GenerationViolation(
              "focusTopic",
              VALIDATION_TOO_LONG,
              Map.of(PARAM_MAX, limits.maxFocusTopicChars())));
    }
    if (screen.rejectionReason(focus).isPresent()) {
      violations.add(FOCUS_TOPIC_NOT_ALLOWED);
      details.add(GenerationViolation.of("focusTopic", VALIDATION_INVALID_VALUE));
    }
    failIfAny(violations, details);
  }

  /**
   * Valida el largo y el texto no permitido de las indicaciones libres del
   * docente.
   *
   * @param instructions indicaciones, posiblemente null
   */
  public void validateInstructions(String instructions) {
    List<String> violations = new ArrayList<>();
    List<GenerationViolation> details = new ArrayList<>();
    if (instructions != null && instructions.length() > limits.maxInstructionsChars()) {
      violations.add(
          "Las indicaciones no pueden superar los "
              + limits.maxInstructionsChars()
              + " caracteres");
      details.add(
          new GenerationViolation(
              "instructions",
              VALIDATION_TOO_LONG,
              Map.of(PARAM_MAX, limits.maxInstructionsChars())));
    }
    if (screen.rejectionReason(instructions).isPresent()) {
      violations.add(INSTRUCTIONS_NOT_ALLOWED);
      details.add(GenerationViolation.of("instructions", VALIDATION_INVALID_VALUE));
    }
    failIfAny(violations, details);
  }

  private static void checkPages(
      DocumentRange range, List<String> violations, List<GenerationViolation> details) {
    Integer from = range.pageFrom();
    Integer to = range.pageTo();
    if (from != null && from < 1 || to != null && to < 1) {
      violations.add("Las páginas se numeran desde 1");
      details.add(
          new GenerationViolation(FIELD_DOCUMENTS, VALIDATION_OUT_OF_RANGE, Map.of(PARAM_MIN, 1)));
    } else if (from != null && to != null && from > to) {
      violations.add("El rango de páginas es inválido: empieza después de terminar");
      details.add(GenerationViolation.of(FIELD_DOCUMENTS, VALIDATION_INVALID_VALUE));
    }
  }

  // Un tipo por fila, cantidades dentro del tope y suma igual a lo pedido.
  // Sin el tope, cantidades enormes desbordan y suman justo lo pedido.
  private static void checkDistribution(
      PlanRequest request,
      int maxQuestions,
      List<String> violations,
      List<GenerationViolation> details) {
    List<TypeDistribution> rows = request.distribution();
    boolean invalidRow =
        rows.stream().anyMatch(row -> row.type() == null || hasCountOutOfRange(row, maxQuestions));
    boolean repeated =
        rows.stream().map(TypeDistribution::type).distinct().count() != rows.size();
    if (invalidRow
        || repeated
        || rows.stream().mapToLong(TypeDistribution::total).sum() != request.total()) {
      violations.add(
          "La distribución debe tener un tipo por fila, cantidades entre 0 y "
              + maxQuestions
              + " y sumar "
              + request.total());
      details.add(
          new GenerationViolation(
              FIELD_DISTRIBUTION, VALIDATION_INVALID_VALUE, Map.of("sum", request.total())));
    }
    if (!invalidRow && rows.stream().anyMatch(GenerationRequestValidator::hasInvalidChoices)) {
      violations.add(
          "Las formas de la distribución son solo de opción múltiple, una por pregunta, "
              + "de 2 a 6 opciones y con alguna incorrecta");
      details.add(GenerationViolation.of(FIELD_DISTRIBUTION, VALIDATION_INVALID_VALUE));
    }
  }

  private static boolean hasCountOutOfRange(TypeDistribution row, int maxQuestions) {
    return IntStream.of(row.easy(), row.medium(), row.hard())
        .anyMatch(count -> count < 0 || count > maxQuestions);
  }

  // Las formas son de la opción múltiple: una posible por cada pregunta del tipo.
  private static boolean hasInvalidChoices(TypeDistribution row) {
    if (row.choices().isEmpty()) {
      return false;
    }
    return row.type() != QuestionType.MULTIPLE_CHOICE
        || row.choices().size() != row.total()
        || !row.choices().stream().allMatch(ChoiceConfig::isValid);
  }

  private static <E> void checkPercents(
      Map<E, Integer> percents, String label, String field, List<String> violations,
      List<GenerationViolation> details) {
    boolean outOfRange = percents.values().stream().anyMatch(p -> p < 0 || p > FULL_PERCENT);
    int sum = percents.values().stream().mapToInt(Integer::intValue).sum();
    if (outOfRange || sum != FULL_PERCENT) {
      violations.add(label + " deben ser enteros entre 0 y 100 y sumar 100");
      details.add(
          new GenerationViolation(
              field,
              VALIDATION_INVALID_VALUE,
              Map.of(PARAM_MIN, 0, PARAM_MAX, FULL_PERCENT, "sum", FULL_PERCENT)));
    }
  }

  private static void failIfAny(
      List<String> violations, List<GenerationViolation> details) {
    if (!violations.isEmpty()) {
      throw new InvalidGenerationRequestException(violations, details);
    }
  }
}
