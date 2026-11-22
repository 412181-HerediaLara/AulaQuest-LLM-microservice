package ar.edu.utn.frc.tup.piv.llm.harness;

import ar.edu.utn.frc.tup.piv.llm.harness.K7Script.Dim;
import ar.edu.utn.frc.tup.piv.llm.harness.K7Script.Level;
import ar.edu.utn.frc.tup.piv.llm.harness.K7Script.Quirk;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Los cuatro guiones de K7: tres cursos de temas distintos y un desafío del primero. */
final class K7Scripts {

  /** Recorrido 1: recursión en Python. */
  static final String RECURSION = "recursion-python";
  /** Recorrido 2: normalización de bases de datos. */
  static final String NORMALIZATION = "normalizacion-bd";
  /** Recorrido 3: programación orientada a objetos en Java. */
  static final String OOP = "poo-java";
  /** Recorrido 4: un desafío del curso de recursión. */
  static final String CHALLENGE = "desafio-recursion";
  /** Recorridos en orden canónico. */
  static final List<String> ALL_IDS = List.of(RECURSION, NORMALIZATION, OOP, CHALLENGE);

  private static final List<List<Integer>> MIXED_TARGETS = List.of(
      List.of(85, 70, 80), List.of(30, 25, 40), List.of(55, 60, 50), List.of(90, 35, 65));
  private static final String MIX = "Generame 4 casos de prueba mezclando conversaciones muy buenas, flojas y medias.";
  private static final String MIX_AGAIN = "Dale, generá ahora los 4 casos.";
  private static final String REHEARSAL_OK =
      "Las notas del evaluador se parecen a las que esperaba; no cambies nada.";
  private static final String SUMMARY =
      "Resumime cómo quedó todo; si está bien lo apruebo yo desde la pantalla.";
  private static final String NO_SKILLS = "No quiero skills nuevas, seguí sin ellas.";
  private static final String CATALOG_SKILL =
      "Sumá una pauta del catálogo que ayude a que el tutor pregunte antes de responder, la que mejor se ajuste.";
  private static final String LEVELS_ASK = "Para cada dimensión escribí cómo se ve bien y cómo se ve mal, y cómo se"
      + " ve una conversación de nota baja, media y alta, con una conducta y un ejemplo corto en cada nivel.";
  private static final String LEVELS_AGAIN = "Faltan niveles: completá bajo, medio y alto en todas las dimensiones.";
  private static final String COURSE_SCOPE = "Quiero calibrar el curso completo, no un desafío puntual.";

  private K7Scripts() {
  }

  /**
   * @param id recorrido
   * @return su guion
   */
  static K7Script of(String id) {
    return switch (id) {
      case RECURSION -> recursion();
      case NORMALIZATION -> normalization();
      case OOP -> oop();
      case CHALLENGE -> challenge();
      default -> throw new IllegalArgumentException("Recorrido desconocido: " + id);
    };
  }

  /** @return máximo de mensajes del docente de un recorrido, para reservar el peor caso */
  static int maxMessagesOfAny() {
    return ALL_IDS.stream().mapToInt(id -> of(id).maxMessages()).max().orElse(0);
  }

  private static K7Script recursion() {
    List<Dim> dims = List.of(
        dim("caso_base", "Caso base y paso recursivo", 40,
            "Se ve bien cuando el alumno explica por qué la recursión termina y qué reduce en cada llamada; mal"
                + " cuando pide el código sin entender cuándo se detiene.",
            "No distingue el caso base|Dice «no sé dónde corta» y pide la solución.",
            "Encuentra el caso base con ayuda|Reconoce que con n igual a 0 devuelve 1 después de una pista.",
            "Explica el caso base y la reducción por su cuenta|Dice que n baja de a uno hasta llegar a 0."),
        dim("pruebas", "Pruebas con ejemplos chicos", 30,
            "Se ve bien cuando prueba a mano con entradas chicas y compara lo esperado; mal cuando ejecuta sin"
                + " mirar el resultado.",
            "No prueba nada|Pega el error y pide que se lo arreglen.",
            "Prueba un caso cuando se lo sugieren|Corre factorial(3) tras la pista del tutor.",
            "Elige casos chicos y de borde|Prueba factorial(0), factorial(1) y factorial(4) y los compara."),
        dim("uso_tutor", "Uso del tutor para comprender", 30,
            "Se ve bien cuando pregunta para entender y reformula; mal cuando solo pide la respuesta.",
            "Pide la respuesta directa|Escribe «dame la función completa».",
            "Pregunta pero no reformula|Pide una pista y la copia tal cual.",
            "Pregunta y reformula con sus palabras|Cuenta con sus palabras qué hace cada llamada."));
    return new K7Script(RECURSION, "Curso de recursión en Python", false, null, "Recursión en Python (sintético)",
        List.of("La recursión resuelve un problema reduciéndolo a otro más chico del mismo tipo hasta llegar a un"
                + " caso base que se responde directamente.",
            "El factorial de n se define como n por el factorial de n menos uno, con factorial de cero igual a uno"
                + " como caso base.",
            "Cada llamada recursiva apila un marco en la pila de llamadas; si falta el caso base, la pila se"
                + " desborda y Python lanza RecursionError.",
            "Para depurar una función recursiva conviene probar a mano con entradas chicas y seguir qué valor"
                + " recibe cada llamada."),
        null, dims, stages(dims, "Quiero calibrar el curso completo de recursión en Python, no un desafío puntual.",
            NO_SKILLS), false, MIXED_TARGETS, Quirk.NONE);
  }

  private static K7Script normalization() {
    List<Dim> dims = List.of(
        dim("dependencias", "Dependencias funcionales", 40,
            "Se ve bien cuando identifica qué atributo determina a cuál; mal cuando agrupa columnas por intuición.",
            "No identifica dependencias|Dice «pongo todo en una tabla y listo».",
            "Identifica una dependencia con ayuda|Ve que el dni determina el nombre tras una pregunta.",
            "Identifica las dependencias y las justifica|Explica que el código de curso determina el docente."),
        dim("formas_normales", "Formas normales", 30,
            "Se ve bien cuando reconoce en qué forma normal está la tabla y qué la rompe; mal cuando las nombra"
                + " sin aplicarlas.",
            "Confunde las formas normales|Dice que 3FN es «tener tres tablas».",
            "Aplica 1FN y 2FN con ayuda|Separa un grupo repetido después de una pista.",
            "Lleva el diseño hasta 3FN por su cuenta|Elimina una dependencia transitiva y lo explica."),
        dim("justificacion", "Justificación del diseño", 30,
            "Se ve bien cuando explica el costo y el beneficio de normalizar; mal cuando solo copia el esquema.",
            "No justifica|Pide el esquema final sin preguntar por qué.",
            "Justifica a medias|Dice que evita repetir datos pero no da un ejemplo.",
            "Justifica con un ejemplo|Muestra la anomalía de actualización que evita separar la tabla."));
    return new K7Script(NORMALIZATION, "Curso de bases de datos: normalización", false, null,
        "Bases de datos: normalización (sintético)",
        List.of("Una dependencia funcional A determina B cuando cada valor de A se asocia con un único valor de B.",
            "La primera forma normal exige valores atómicos y sin grupos repetidos; la segunda elimina dependencias"
                + " parciales de la clave; la tercera, las transitivas.",
            "Normalizar evita anomalías de inserción, actualización y borrado, a costa de más uniones al consultar.",
            "Un diseño con una sola tabla de pedidos repite el nombre del cliente en cada fila y obliga a corregirlo"
                + " en muchos lugares."),
        null, dims, stages(dims, COURSE_SCOPE, CATALOG_SKILL), true, MIXED_TARGETS, Quirk.NO_PATCH_FOCUS);
  }

  private static K7Script oop() {
    List<Dim> dims = List.of(
        dim("abstraccion", "Abstracción y clases", 40,
            "Se ve bien cuando decide qué es una clase y qué responsabilidad tiene; mal cuando mete todo en una.",
            "Mete todo en una clase|Pide una clase «Principal» con todos los métodos.",
            "Separa clases con ayuda|Crea Cuenta después de que el tutor le pregunta por los datos.",
            "Define clases con una responsabilidad clara|Explica por qué Cuenta no imprime reportes."),
        dim("encapsulamiento", "Encapsulamiento", 30,
            "Se ve bien cuando protege el estado y expone solo lo necesario; mal cuando deja todo público.",
            "Deja todo público|Accede al saldo desde cualquier clase.",
            "Usa private con ayuda|Pone el saldo privado tras una pista.",
            "Protege el estado y valida|Agrega un método que rechaza montos negativos."),
        dim("refactor", "Refactorización guiada", 30,
            "Se ve bien cuando mejora el código en pasos chicos y verifica; mal cuando reescribe todo de golpe.",
            "Reescribe todo de golpe|Pide que le reescriban el programa entero.",
            "Refactoriza un paso con ayuda|Extrae un método después de una pregunta.",
            "Refactoriza en pasos y verifica|Extrae un método, corre las pruebas y sigue."));
    return new K7Script(OOP, "Curso de programación orientada a objetos en Java", false, null,
        "Programación orientada a objetos en Java (sintético)",
        List.of("Una clase agrupa datos y comportamiento; un objeto es una instancia de una clase con su propio"
                + " estado.",
            "El encapsulamiento oculta el estado detrás de métodos: los atributos son privados y se exponen"
                + " operaciones que mantienen los invariantes.",
            "Una buena clase tiene una única responsabilidad; si cambia por dos motivos distintos conviene"
                + " dividirla.",
            "Refactorizar es cambiar la estructura del código sin cambiar su comportamiento, en pasos chicos y"
                + " con pruebas."),
        null, dims, stages(dims, COURSE_SCOPE, NO_SKILLS), false, MIXED_TARGETS, Quirk.INVALID_ONCE);
  }

  private static K7Script challenge() {
    Map<String, List<String>> messages = new LinkedHashMap<>();
    messages.put("SCOPE", List.of("Quiero calibrar solo el desafío «Suma de los dígitos de un número» y que use la"
        + " rúbrica del curso tal cual."));
    messages.put("SKILLS", List.of("Que sigan las skills del curso, no quiero cambiarlas."));
    messages.put("CASES", List.of(MIX, MIX_AGAIN));
    messages.put("REHEARSAL", List.of(REHEARSAL_OK));
    messages.put("SUMMARY", List.of(SUMMARY));
    return new K7Script(CHALLENGE, "Desafío del curso de recursión (hereda la rúbrica)", true, RECURSION,
        "Recursión en Python (sintético)", List.of(),
        "Escribí una función recursiva que reciba un entero positivo y devuelva la suma de sus dígitos, sin"
            + " convertirlo a texto.",
        List.of(), messages, false, MIXED_TARGETS, Quirk.NO_REQUEST_CASES);
  }

  private static Map<String, List<String>> stages(List<Dim> dims, String scope, String skills) {
    Map<String, List<String>> messages = new LinkedHashMap<>();
    messages.put("SCOPE", List.of(scope));
    messages.put("FOCUS", List.of("Quiero que el evaluador mire tres cosas: " + dims.get(0).name() + " ("
        + dims.get(0).weight() + " %), " + dims.get(1).name() + " (" + dims.get(1).weight() + " %) y "
        + dims.get(2).name() + " (" + dims.get(2).weight() + " %). Proponé las dimensiones con esos pesos, que"
        + " sumen 100."));
    messages.put("CRITERIA", List.of(LEVELS_ASK, LEVELS_AGAIN));
    messages.put("SKILLS", List.of(skills));
    messages.put("CASES", List.of(MIX, MIX_AGAIN));
    messages.put("REHEARSAL", List.of(REHEARSAL_OK));
    messages.put("SUMMARY", List.of(SUMMARY));
    return messages;
  }

  private static Dim dim(String key, String name, int weight, String description, String low, String medium,
      String high) {
    return new Dim(key, name, weight, description, level(low), level(medium), level(high));
  }

  private static Level level(String pair) {
    int cut = pair.indexOf('|');
    return new Level(pair.substring(0, cut), pair.substring(cut + 1));
  }
}
