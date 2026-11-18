package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

// Bundle de rúbrica con esquema 2: el formato único de los tres caminos
// (docente con su IA, copiloto de la plataforma y pegado externo). Ya pasó
// las reglas del lector; el contexto y las instrucciones son texto no
// confiable que el evaluador debe tratar como dato.
/** @param scope curso o desafío, con el desafío al que pertenece
 * @param context datos libres del curso o del desafío, tal cual vinieron
 * @param teacherPrompt instrucciones del docente al evaluador, o null
 * @param skills referencias al catálogo o skills en línea, en orden
 * @param dimensions dimensiones con pesos que suman 100; vacío = hereda
 * @param goldenCases casos con nota de referencia por cada dimensión */
public record RubricBundleV2(Scope scope, Map<String, String> context, String teacherPrompt,
    List<BundleSkill> skills, List<Dimension> dimensions, List<GoldenCase> goldenCases) {
  /** Única versión que identifica este formato. */
  public static final int SCHEMA_VERSION = 2;
  /** Largo máximo de las instrucciones del docente. */
  public static final int MAX_TEACHER_PROMPT = 8000;
  /** Largo máximo del markdown de una skill en línea. */
  public static final int MAX_SKILL_MARKDOWN = 4000;
  /** Largo máximo del markdown sumando todas las skills en línea. */
  public static final int MAX_SKILLS_MARKDOWN = 12000;

  /** Copia las colecciones; la forma ya la validó el lector. */
  public RubricBundleV2 {
    context = copyContext(context);
    skills = copySkills(skills);
    dimensions = List.copyOf(dimensions);
    goldenCases = List.copyOf(goldenCases);
  }

  private static Map<String, String> copyContext(Map<String, String> source) {
    return source == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(source));
  }

  private static List<BundleSkill> copySkills(List<BundleSkill> source) {
    return source == null ? List.of() : List.copyOf(source);
  }

  /** @return curso o desafío */
  public BundleKind kind() {
    return scope.kind();
  }

  /** @return desafío al que pertenece, o {@code null} si es de curso */
  public UUID challengeId() {
    return scope.challengeId();
  }

  /** @return si el desafío hereda la rúbrica de la calibración activa del curso
   *     (el bundle no trajo dimensiones) */
  public boolean inheritsRubric() {
    return dimensions.isEmpty();
  }

  /** @return si el desafío hereda las skills que rigen al curso (CHALLENGE sin la
   *     clave {@code skills}); con {@code []} no tiene ninguna y con una lista
   *     las reemplaza */
  public boolean inheritsSkills() {
    return kind() == BundleKind.CHALLENGE && !scope.skillsGiven();
  }

  /** @return las claves de las dimensiones, en orden */
  public List<String> keys() {
    return dimensions.stream().map(Dimension::key).toList();
  }

  /** Dimensión propia del docente; los niveles son opcionales.
   * @param key clave en snake_case, única dentro del bundle
   * @param name nombre visible
   * @param weight peso ya normalizado; las dimensiones suman 100
   * @param description qué evalúa la dimensión
   * @param anchors niveles bajo, medio y alto, o {@code null} si no se cargaron
   */
  public record Dimension(String key, String name, BigDecimal weight, String description, RubricAnchors anchors) { }

  /** Ámbito del bundle: curso o desafío.
   * @param kind curso o desafío
   * @param challengeId desafío al que pertenece; solo con CHALLENGE
   * @param skillsGiven si el bundle trajo la clave skills, aunque vacía */
  public record Scope(BundleKind kind, UUID challengeId, boolean skillsGiven) { }

  // Caso de golden set del bundle v2.
  /** @param targetLevel ancla que busca cubrir, o null
   * @param transcript conversación alumno-tutor
   * @param referenceScores nota de referencia (0 a 100) por dimensión
   * @param scoreJustifications justificación por clave de dimensión
   * @param scoreSources procedencia de cada nota por dimensión
   * @param challengeContext enunciado del desafío para este caso, o null */
  public record GoldenCase(String targetLevel, List<ProposedGoldenCase.Turn> transcript,
      Map<String, Integer> referenceScores, Map<String, String> scoreJustifications,
      Map<String, ReferenceScoreSource> scoreSources, String challengeContext) { }
}
