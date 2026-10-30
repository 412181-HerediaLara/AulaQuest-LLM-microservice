package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Respuesta del agente cuando el material no respalda la mención: la etiqueta
 * con la que empieza el modelo decide si se publica tal cual (charla o tema
 * ajeno al curso) o con el aviso de que no sale del material del curso. */
final class AgentFallbackReply {
  /** Saludo, agradecimiento o charla breve. */
  static final String SMALL_TALK_TAG = "[CHARLA]";
  /** Pedido que no tiene que ver con la materia. */
  static final String OFF_TOPIC_TAG = "[FUERA_DEL_CURSO]";
  /** Tema de la materia que el material no desarrolla. */
  static final String COURSE_TOPIC_TAG = "[TEMA_DEL_CURSO]";

  /** Aviso que se agrega, siempre desde el código, a la orientación sobre un
   * tema del curso que el material no respalda. */
  static final String OUTSIDE_MATERIAL_NOTICE =
      "Ojo: esto no sale del material del curso, así que tomalo como una orientación general y"
          + " confirmalo con el material o con tu docente.";

  /** Cualquiera de las etiquetas, en cualquier lugar del texto. */
  private static final Pattern TAG =
      Pattern.compile("\\[\\s*(CHARLA|FUERA_DEL_CURSO|TEMA_DEL_CURSO)\\s*]", Pattern.CASE_INSENSITIVE);
  /** La etiqueta al principio, tolerando el marcado que a veces la rodea. */
  private static final Pattern LEADING_TAG =
      Pattern.compile("[*_\\s]*" + TAG.pattern() + "[*_]*", Pattern.CASE_INSENSITIVE);

  private AgentFallbackReply() { }

  /** Qué tipo de mensaje reconoció el modelo. */
  enum Kind {
    /** Saludo o charla: se publica tal cual. */
    SMALL_TALK,
    /** No es de la materia: se publica el rechazo amable tal cual. */
    OFF_TOPIC,
    /** Tema del curso fuera del material: se publica con el aviso. */
    COURSE_TOPIC
  }

  /** @param kind lo que reconoció el modelo
   * @param text la respuesta sin etiquetas */
  record Parsed(Kind kind, String text) { }

  /** Sin etiqueta reconocible se toma como tema del curso: el aviso sobra en
   * una charla, pero nunca falta en una orientación sin fuente.
   * @param reply texto del modelo, puede ser {@code null}
   * @return el tipo y la respuesta sin etiquetas */
  static Parsed parse(String reply) {
    String text = reply == null ? "" : reply.strip();
    Matcher leading = LEADING_TAG.matcher(text);
    Kind kind = leading.lookingAt() ? kindOf(leading.group(1)) : Kind.COURSE_TOPIC;
    String clean = TAG.matcher(text).replaceAll("").replaceFirst("^[*_\\s]+", "").replaceAll("[ \\t]{2,}", " ");
    return new Parsed(kind, clean.strip());
  }

  /** @param parsed respuesta interpretada
   * @param maxChars largo máximo del texto publicado, aviso incluido
   * @return el texto acotado, con el aviso si es un tema del curso; vacío si
   *     el modelo no dijo nada */
  static String publishable(Parsed parsed, int maxChars) {
    if (parsed.text().isBlank()) {
      return "";
    }
    if (parsed.kind() != Kind.COURSE_TOPIC) {
      return AgentAnswerLength.shorten(parsed.text(), maxChars);
    }
    String body = AgentAnswerLength.shorten(parsed.text(), maxChars - OUTSIDE_MATERIAL_NOTICE.length() - 1);
    return body + " " + OUTSIDE_MATERIAL_NOTICE;
  }

  private static Kind kindOf(String tag) {
    return switch (tag.toUpperCase(Locale.ROOT)) {
      case "CHARLA" -> Kind.SMALL_TALK;
      case "FUERA_DEL_CURSO" -> Kind.OFF_TOPIC;
      default -> Kind.COURSE_TOPIC;
    };
  }
}
