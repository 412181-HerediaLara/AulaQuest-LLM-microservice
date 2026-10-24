package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

// Catálogo de rúbricas predefinidas del corrector (L4, D5 del registro
// 2026-10-23), versionado en el código. Solo lista la versión vigente: el
// texto ya queda copiado en la pregunta, así que una versión nueva no
// cambia las preguntas que ya la eligieron.
/** Rúbricas predefinidas para el camino con IA del corrector. */
public final class PredefinedRubrics {

  /** Id de la rúbrica por defecto. */
  public static final String DEFAULT_ID = "general-criteria";

  /** Cantidad de rúbricas por defecto que exige el catálogo. */
  private static final long REQUIRED_DEFAULTS = 1;

  /** Catálogo vigente, validado al cargar la clase. */
  private static final List<PredefinedRubric> CATALOG = validated(List.of(
      new PredefinedRubric(DEFAULT_ID, 1, "Criterio general",
          "Para cualquier pregunta abierta. Es la que se usa si la pregunta no tiene rúbrica.",
          "La respuesta es correcta si responde lo que pide el enunciado, sin errores conceptuales y de "
              + "acuerdo con el material de referencia. Puntaje 1 si es correcta y completa, entre 0 y 1 "
              + "si es parcialmente correcta, 0 si es incorrecta, ajena a la pregunta o vacía de contenido.",
          true),
      new PredefinedRubric("concept-explanation", 1, "Concepto explicado",
          "Para preguntas que piden explicar un concepto, no solo nombrarlo.",
          "La respuesta es correcta si explica con palabras propias el concepto que pide el enunciado: "
              + "qué es y por qué o para qué se usa, de acuerdo con el material de referencia. Puntaje 1 "
              + "si lo explica bien y completo, 0,5 si solo lo nombra o lo define sin explicarlo, 0 si lo "
              + "confunde con otro concepto o tiene un error conceptual.",
          false),
      new PredefinedRubric("definition-elements", 1, "Definición con sus elementos",
          "Para preguntas que piden definir algo con sus partes o características esenciales.",
          "La respuesta es correcta si define lo que pide el enunciado e incluye sus elementos o "
              + "características esenciales según el material de referencia. Puntaje proporcional a los "
              + "elementos esenciales presentes, 1 si están todos. Puntaje 0 si la definición contradice "
              + "el material o describe otra cosa.",
          false),
      new PredefinedRubric("comparison", 1, "Comparación",
          "Para preguntas que piden comparar o diferenciar dos conceptos.",
          "La respuesta es correcta si compara los conceptos que pide el enunciado con al menos una "
              + "semejanza y una diferencia relevantes y correctas según el material de referencia. "
              + "Puntaje 1 si da semejanzas y diferencias correctas, 0,5 si solo da semejanzas o solo "
              + "diferencias, 0 si atribuye a un concepto lo que corresponde al otro o no compara.",
          false),
      new PredefinedRubric("applied-example", 1, "Aplicación con ejemplo",
          "Para preguntas que piden un ejemplo o aplicar un concepto a un caso.",
          "La respuesta es correcta si da un ejemplo o caso concreto en el que el concepto del "
              + "enunciado se aplica bien y explica por qué el ejemplo corresponde. Puntaje 1 si el "
              + "ejemplo es correcto y está justificado, 0,5 si es correcto pero no lo justifica, 0 si "
              + "no corresponde al concepto o solo repite la definición.",
          false),
      new PredefinedRubric("process-steps", 1, "Pasos de un proceso",
          "Para preguntas que piden describir un proceso o procedimiento en orden.",
          "La respuesta es correcta si describe los pasos del proceso que pide el enunciado en el orden "
              + "correcto, de acuerdo con el material de referencia. Puntaje proporcional a los pasos "
              + "correctos y bien ordenados, 1 si están todos. Puntaje 0 si omite los pasos centrales o "
              + "los ordena de forma que el proceso no funcionaría.",
          false)));

  private PredefinedRubrics() { }

  /** @return el catálogo vigente, en el orden en que se muestra */
  public static List<PredefinedRubric> all() {
    return CATALOG;
  }

  /** @return la rúbrica que se usa cuando la pregunta no trae una */
  public static PredefinedRubric defaultRubric() {
    return CATALOG.stream().filter(PredefinedRubric::isDefault).findFirst().orElseThrow();
  }

  /** Exige ids sin repetir y exactamente una rúbrica por defecto.
   * @param catalog rúbricas a validar
   * @return el mismo catálogo, inmutable
   * @throws IllegalStateException si el catálogo no es válido */
  static List<PredefinedRubric> validated(List<PredefinedRubric> catalog) {
    Set<String> ids = new HashSet<>();
    long defaults = 0;
    for (PredefinedRubric rubric : catalog) {
      if (!ids.add(rubric.id())) {
        throw new IllegalStateException("Rúbrica predefinida repetida: " + rubric.id());
      }
      if (rubric.isDefault()) {
        defaults++;
      }
    }
    if (defaults != REQUIRED_DEFAULTS) {
      throw new IllegalStateException("El catálogo necesita exactamente una rúbrica por defecto");
    }
    return List.copyOf(catalog);
  }
}
