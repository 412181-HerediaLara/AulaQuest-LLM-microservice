package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Respuesta del agente conversacional: la etiqueta con la que empieza el
 * modelo dice de dónde sale lo que contesta, y el código decide con eso si
 * lleva citas o el aviso de que no sale del material. El modelo no decide el
 * aviso: lo agrega siempre el código. */
final class AgentReply {
  /** Respuesta con lo que dice el material recuperado. */
  static final String MATERIAL_TAG = "[MATERIAL]";
  /** Tema de la materia que el material no cubre: responde con lo que sabe. */
  static final String COURSE_TOPIC_TAG = "[TEMA_DEL_CURSO]";
  /** Saludo, agradecimiento o charla breve. */
  static final String SMALL_TALK_TAG = "[CHARLA]";
  /** Pedido que no tiene que ver con la materia. */
  static final String OFF_TOPIC_TAG = "[FUERA_DEL_CURSO]";
  /** Resumen de un tema con lo que dicen las fuentes; solo en el cuaderno. */
  static final String SUMMARY_TAG = "[RESUMEN]";

  /** Aviso que se agrega, siempre desde el código, a una respuesta sobre un
   * tema del curso que no sale del material. */
  static final String OUTSIDE_MATERIAL_NOTICE =
      "(Esto no está en el material del curso: es conocimiento general, así que confirmalo con tu"
          + " docente.)";

  /** Aviso del cuaderno del alumno: ahí un tema del curso que las fuentes no
   * cubren no se responde con conocimiento general, solo se avisa. */
  static final String NOT_IN_SOURCES_NOTICE =
      "(Esto no sale de las fuentes que elegiste: probá con otra fuente que lo cubra.)";

  /** Cualquiera de las etiquetas, en cualquier lugar del texto. */
  private static final Pattern TAG = Pattern.compile(
      "\\[\\s*(MATERIAL|TEMA_DEL_CURSO|CHARLA|FUERA_DEL_CURSO|RESUMEN)\\s*]", Pattern.CASE_INSENSITIVE);
  /** La etiqueta al principio, tolerando el marcado que a veces la rodea. */
  private static final Pattern LEADING_TAG =
      Pattern.compile("[*_\\s]*" + TAG.pattern() + "[*_]*", Pattern.CASE_INSENSITIVE);

  private AgentReply() { }

  /** De dónde sale lo que contesta el agente. */
  enum Kind {
    /** Del material recuperado: lleva sus citas. */
    MATERIAL,
    /** De lo que sabe el modelo sobre un tema del curso: lleva el aviso. */
    COURSE_TOPIC,
    /** Saludo o charla: se publica tal cual. */
    SMALL_TALK,
    /** No es de la materia: se publica el rechazo amable tal cual. */
    OFF_TOPIC,
    /** Resumen de un tema con las fuentes: lleva sus citas y se puede guardar. */
    SUMMARY;

    /** @return si la respuesta sale del material y lleva sus citas */
    boolean cites() {
      return this == MATERIAL || this == SUMMARY;
    }
  }

  /** @param kind de dónde sale la respuesta
   * @param text la respuesta sin etiquetas */
  record Parsed(Kind kind, String text) { }

  /** @param reply texto del modelo, puede ser {@code null}
   * @param supported si el material recuperado respalda la mención
   * @return el tipo y la respuesta sin etiquetas */
  static Parsed parse(String reply, boolean supported) {
    return parse(reply, supported, supported);
  }

  // Sin etiqueta, la respuesta sale del material si el material la respalda y
  // si no es un tema del curso: el aviso sobra en una charla, pero nunca falta
  // en una respuesta sin fuente. Un [MATERIAL] explícito vale con cualquier
  // material que haya leído el modelo, aunque no llegue al umbral, porque
  // lleva las citas de ese material; sin material se publica como tema del
  // curso.
  /** @param reply texto del modelo, puede ser {@code null}
   * @param supported si el material recuperado respalda la mención
   * @param hasMaterial si el modelo leyó algún fragmento del material
   * @return el tipo y la respuesta sin etiquetas */
  static Parsed parse(String reply, boolean supported, boolean hasMaterial) {
    String text = reply == null ? "" : reply.strip();
    Matcher leading = LEADING_TAG.matcher(text);
    boolean tagged = leading.lookingAt();
    Kind kind = tagged ? kindOf(leading.group(1)) : Kind.MATERIAL;
    if (kind.cites() && !(tagged ? hasMaterial : supported)) {
      kind = Kind.COURSE_TOPIC;
    }
    return new Parsed(kind, clean(text));
  }

  /** @param text texto del modelo, puede ser {@code null}
   * @return el texto sin etiquetas */
  static String clean(String text) {
    if (text == null) {
      return "";
    }
    return TAG.matcher(text).replaceAll("").replaceFirst("^[*_\\s]+", "")
        .replaceAll("[ \\t]{2,}", " ").strip();
  }

  /** @param kind de dónde sale la respuesta
   * @param maxChars largo máximo de lo que se publica
   * @return cuánto puede ocupar la respuesta para que el aviso también entre */
  static int bodyBudget(Kind kind, int maxChars) {
    return bodyBudget(kind, maxChars, false);
  }

  /** @param kind de dónde sale la respuesta
   * @param maxChars largo máximo de lo que se publica
   * @param notebook si es el cuaderno del alumno, con su propio aviso
   * @return cuánto puede ocupar la respuesta para que el aviso también entre */
  static int bodyBudget(Kind kind, int maxChars, boolean notebook) {
    return kind == Kind.COURSE_TOPIC ? maxChars - notice(notebook).length() - 1 : maxChars;
  }

  /** @param kind de dónde sale la respuesta
   * @param body la respuesta, ya acotada a {@link #bodyBudget(Kind, int)}
   * @return lo que se publica: con el aviso si es un tema del curso */
  static String publishable(Kind kind, String body) {
    return publishable(kind, body, false);
  }

  /** @param kind de dónde sale la respuesta
   * @param body la respuesta, ya acotada a {@link #bodyBudget(Kind, int, boolean)}
   * @param notebook si es el cuaderno del alumno, con su propio aviso
   * @return lo que se publica: con el aviso si es un tema del curso */
  static String publishable(Kind kind, String body, boolean notebook) {
    return kind == Kind.COURSE_TOPIC ? body + " " + notice(notebook) : body;
  }

  private static String notice(boolean notebook) {
    return notebook ? NOT_IN_SOURCES_NOTICE : OUTSIDE_MATERIAL_NOTICE;
  }

  private static Kind kindOf(String tag) {
    return switch (tag.toUpperCase(Locale.ROOT)) {
      case "CHARLA" -> Kind.SMALL_TALK;
      case "FUERA_DEL_CURSO" -> Kind.OFF_TOPIC;
      case "TEMA_DEL_CURSO" -> Kind.COURSE_TOPIC;
      case "RESUMEN" -> Kind.SUMMARY;
      default -> Kind.MATERIAL;
    };
  }
}
