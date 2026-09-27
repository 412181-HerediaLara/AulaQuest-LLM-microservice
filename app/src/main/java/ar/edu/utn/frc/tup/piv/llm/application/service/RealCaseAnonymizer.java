package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.domain.TranscriptSanitizer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import java.util.ArrayList;
import java.util.Set;

/** Anonimiza transcripciones reales para uso como casos de golden set. */
public final class RealCaseAnonymizer {
  /** Nombres de campo (en minúscula) que se eliminan por completo al anonimizar. */
  private static final Set<String> FORBIDDEN =
      Set.of(
          "studentid",
          "student_id",
          "userid",
          "user_id",
          "attemptid",
          "attempt_id",
          "email",
          "studentname",
          "student_name");

  private RealCaseAnonymizer() { }

  /** @param source JSON a anonimizar (caso de golden set, interacción, etc.)
   * @return copia sin campos identificatorios y con el texto anonimizado */
  public static JsonNode anonymize(JsonNode source) {
    return scrub(source.deepCopy());
  }

  private static JsonNode scrub(JsonNode n) {
    if (n instanceof ObjectNode o) {
      var keys = new ArrayList<String>();
      o.fieldNames().forEachRemaining(keys::add);
      for (String k : keys) {
        if (FORBIDDEN.contains(k.toLowerCase(java.util.Locale.ROOT))) {
          o.remove(k);
        } else {
          o.set(k, scrub(o.get(k)));
        }
      }
      return o;
    }
    if (n instanceof ArrayNode a) {
      for (int i = 0; i < a.size(); i++) {
        a.set(i, scrub(a.get(i)));
      }
      return a;
    }
    return n.isTextual() ? new TextNode(TranscriptSanitizer.anonymize(n.asText())) : n;
  }
}
