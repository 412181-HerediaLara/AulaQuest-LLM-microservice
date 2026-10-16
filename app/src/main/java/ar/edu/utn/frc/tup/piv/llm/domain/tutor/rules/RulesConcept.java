package ar.edu.utn.frc.tup.piv.llm.domain.tutor.rules;

import java.util.List;
import java.util.regex.Pattern;

/** Conceptos del catálogo del tutor sin IA, con las palabras que los
 * reconocen y cuatro preguntas guía de lo general a lo concreto. El orden
 * de declaración es la prioridad: el primero que coincide gana. Las
 * palabras se buscan en el mensaje ya sin tildes y en minúsculas. */
public enum RulesConcept {
  /** Funciones que se llaman a sí mismas. */
  RECURSION(
      "recursi|se llama a si mism|caso base|stackoverflow|stack overflow",
      List.of(
          "¿En qué caso tu función ya conoce la respuesta sin volver a llamarse?",
          "¿Ese caso se cumple alguna vez con los valores que reciben las llamadas?",
          "En cada llamada, ¿el valor que pasás se acerca al caso que corta?",
          "Probá a mano con el valor más chico posible: ¿cuántas llamadas hace?")),
  /** Valores ausentes y referencias sin objeto. */
  NULL_VALUES(
      "\\bnull\\b|\\bnulo|nullpointer",
      List.of(
          "¿Qué variable podría no tener un valor asignado cuando la usás?",
          "¿En qué momento se le da valor a esa variable? ¿Pasa siempre antes de usarla?",
          "¿Hay algún camino de tu código en el que esa variable quede sin valor?",
          "Antes de usarla, ¿cómo podrías comprobar que tiene un valor?")),
  /** Arreglos, índices y matrices. */
  ARRAYS(
      "arreglo|\\barray(?!list)|vector|indice|posicion|fuera de rango|outofbounds|matriz",
      List.of(
          "¿Cuál es el primer índice de tu arreglo y cuál es el último?",
          "¿Tu recorrido llega más lejos que el último índice válido?",
          "¿Qué valor tiene el índice en la última vuelta del recorrido?",
          "Probá con un arreglo de un solo elemento: ¿qué índices visita tu código?")),
  /** Listas, mapas y conjuntos. */
  COLLECTIONS(
      "arraylist|hashmap|hashset|\\blist\\b|\\bmap\\b|\\bset\\b|coleccion",
      List.of(
          "¿Qué colección estás usando y por qué elegiste esa?",
          "¿Qué tiene la colección justo antes de la línea donde falla?",
          "¿Estás agregando o quitando elementos mientras la recorrés?",
          "¿Qué pasa con tu código si la colección está vacía?")),
  /** Cadenas de texto y caracteres. */
  STRINGS(
      "\\bstring|cadena|caracter|substring|charat|\\btexto",
      List.of(
          "¿Qué tiene exactamente la cadena en el momento en que la usás?",
          "¿Cómo estás comparando las cadenas? ¿Eso compara el contenido?",
          "¿Desde qué posición empieza a contar los caracteres tu código?",
          "¿Qué pasa con tu código si la cadena está vacía?")),
  /** Bucles y repeticiones. */
  LOOPS(
      "bucle|ciclo|\\bfor\\b|\\bwhile\\b|itera|se repite|no termina|infinit",
      List.of(
          "¿Qué condición tiene que dejar de cumplirse para que tu bucle termine?",
          "¿Qué variable cambia en cada vuelta y cómo cambia?",
          "¿Cuántas vueltas esperás que dé y cuántas da en realidad?",
          "Seguí las dos primeras vueltas a mano: ¿qué valores toman tus variables?")),
  /** Condiciones y decisiones. */
  CONDITIONS(
      "\\bif\\b|\\belse\\b|condicion|\\bswitch\\b",
      List.of(
          "¿Qué tiene que pasar para que tu programa entre en esa condición?",
          "¿Con qué valores entra y con cuáles no?",
          "¿Hay algún caso que ninguna de tus condiciones contempla?",
          "Probá con el valor justo en el límite: ¿entra o no entra?")),
  /** Excepciones y su manejo. */
  EXCEPTIONS(
      "excepcion|exception|\\btry\\b|\\bcatch\\b|\\bthrow",
      List.of(
          "¿Qué excepción aparece y en qué línea de tu código?",
          "¿Qué valor tienen tus variables justo antes de esa línea?",
          "¿Esa situación la podés evitar antes de que ocurra?",
          "Si no la podés evitar, ¿qué debería hacer tu programa en ese caso?")),
  /** Valores que devuelve un método. */
  RETURN_VALUES(
      "\\breturn|retorn|devuelve|devolver",
      List.of(
          "¿Qué tiene que devolver tu método y de qué tipo es?",
          "¿Todos los caminos de tu método llegan a devolver algo?",
          "¿El valor que devolvés es el que calculaste o uno anterior?",
          "Probá con un ejemplo: ¿qué devuelve tu método y qué esperabas?")),
  /** Métodos, parámetros y llamadas. */
  METHODS(
      "metodo|funcion|parametro|argumento",
      List.of(
          "¿Qué recibe tu método y qué tiene que hacer con eso?",
          "¿Los valores que le pasás al llamarlo son los que espera?",
          "¿El método cambia algo afuera de él, o solo devuelve un resultado?",
          "Probá llamarlo solo con un ejemplo simple: ¿hace lo que esperás?")),
  /** Tipos de datos y conversiones. */
  TYPES(
      "\\btipo|\\bint\\b|\\bdouble\\b|\\bcast|conversi|convert|entero|decimal",
      List.of(
          "¿De qué tipo es cada valor que estás usando en esa cuenta?",
          "¿Qué pasa cuando combinás un entero con un decimal en Java?",
          "¿En qué momento se convierte el valor y se pierde algo?",
          "Probá con un ejemplo: ¿qué resultado esperabas y cuál obtenés?")),
  /** Clases, objetos y constructores. */
  OBJECTS(
      "\\bclase|objeto|constructor|atributo|instancia",
      List.of(
          "¿Qué representa tu clase y qué datos tiene que guardar?",
          "¿Dónde se crea el objeto y con qué valores empieza?",
          "¿El constructor deja todos los atributos con un valor válido?",
          "¿Estás usando el mismo objeto o uno nuevo cada vez?"));

  /** Palabras que reconocen el concepto en el mensaje del alumno. */
  private final Pattern messageWords;
  /** Preguntas guía, de la más general a la más concreta. */
  private final List<String> questionList;

  RulesConcept(String words, List<String> questionsParam) {
    this.messageWords = Pattern.compile(words);
    this.questionList = questionsParam;
  }

  /** @param normalized mensaje sin tildes y en minúsculas
   * @return si el mensaje nombra el concepto */
  boolean mentionedIn(String normalized) {
    return messageWords.matcher(normalized).find();
  }

  /** @return preguntas guía, de la más general a la más concreta */
  public List<String> questions() {
    return questionList;
  }
}
