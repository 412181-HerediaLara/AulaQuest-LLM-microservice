package ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch;

/** Un motivo por el que una operación del parche no se aplica.
 * @param path ruta JSON pointer de la operación o del campo ({@code /patch/2/op})
 * @param code código estable del motivo
 * @param message texto corto para registro, sin datos del docente */
public record CopilotPatchViolation(String path, String code, String message) {

  /** Operación fuera de la lista cerrada. */
  public static final String UNKNOWN_OP = "UNKNOWN_OP";
  /** Operación que el autor no puede enviar. */
  public static final String NOT_ALLOWED_FOR_AUTHOR = "NOT_ALLOWED_FOR_AUTHOR";
  /** Operación que toca un elemento fuera del foco. */
  public static final String OUT_OF_FOCUS = "OUT_OF_FOCUS";
  /** Campo obligatorio ausente. */
  public static final String REQUIRED = "REQUIRED";
  /** Tipo JSON incorrecto. */
  public static final String INVALID_TYPE = "INVALID_TYPE";
  /** Texto por encima del largo máximo. */
  public static final String TOO_LONG = "TOO_LONG";
  /** Número fuera de rango. */
  public static final String OUT_OF_RANGE = "OUT_OF_RANGE";
  /** Clave de dimensión con formato inválido. */
  public static final String INVALID_KEY = "INVALID_KEY";
  /** Valor que no pertenece a la lista permitida. */
  public static final String INVALID_VALUE = "INVALID_VALUE";
  /** Dimensión que no existe en el borrador. */
  public static final String UNKNOWN_DIMENSION = "UNKNOWN_DIMENSION";
  /** Caso que no existe en el borrador. */
  public static final String CASE_NOT_FOUND = "CASE_NOT_FOUND";
  /** Cantidad de elementos fuera de rango. */
  public static final String COUNT_OUT_OF_RANGE = "COUNT_OUT_OF_RANGE";
  /** Más dimensiones de las admitidas. */
  public static final String TOO_MANY_DIMENSIONS = "TOO_MANY_DIMENSIONS";
  /** Parche que no es un arreglo. */
  public static final String NOT_ARRAY = "NOT_ARRAY";
  /** Foco mal formado. */
  public static final String FOCUS_INVALID = "FOCUS_INVALID";
  /** Clave de skill que no está en el catálogo visible para el docente. */
  public static final String SKILL_UNKNOWN = "SKILL_UNKNOWN";
  /** Skill que se quiere quitar y no está en el borrador. */
  public static final String SKILL_NOT_SELECTED = "SKILL_NOT_SELECTED";
  /** Skill en línea que el sanitizador o el tope de largo rechazan. */
  public static final String SKILL_CONTENT_REJECTED = "SKILL_CONTENT_REJECTED";
  /** La rúbrica del desafío es la del curso y no se edita desde acá. */
  public static final String RUBRIC_INHERITED = "RUBRIC_INHERITED";
  /** El curso no tiene calibración activa: no hay rúbrica que heredar. */
  public static final String CHALLENGE_RUBRIC_NOT_INHERITABLE = "CHALLENGE_RUBRIC_NOT_INHERITABLE";
  /**
   * La apertura de una etapa de enfoque, criterios o skills anunció una propuesta
   * pero no trae parche, y la etapa no tiene propuesta pendiente ni está completa.
   */
  public static final String OPENING_WITHOUT_PROPOSAL = "OPENING_WITHOUT_PROPOSAL";
}
