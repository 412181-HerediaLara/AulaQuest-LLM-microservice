package ar.edu.utn.frc.tup.piv.llm.application.service.openanswer;

import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.AnswerTerms;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.TeacherKeyTerm;
import java.util.List;
import java.util.Objects;

// Valida lo que el docente deja al corregir (registro 2026-11-19): los
// términos clave con sus sinónimos. Junta los motivos con la ruta de cada
// elemento y nunca repite el texto.
/** Validación de los términos del docente. */
final class TeacherInputsValidator {

  /** Términos del docente que acepta una pregunta. */
  static final int KEY_TERMS_MAX = 50;

  /** Sinónimos que acepta cada término del docente. */
  static final int SYNONYMS_MAX = 10;

  /** Largo máximo de un término o de un sinónimo del docente. */
  static final int KEY_TERM_MAX_CHARS = 100;

  private TeacherInputsValidator() { }

  // Cada término necesita una palabra de al menos tres letras, como las que
  // compara el corrector. Vacía o ausente equivale a no mandarlos.
  /** @param terms términos tal como llegan, posiblemente null
   * @param violations donde se suman los motivos de rechazo
   * @return los términos, sin los null; vacía si no vino ninguno */
  static List<TeacherKeyTerm> keyTerms(List<TeacherKeyTerm> terms, List<String> violations) {
    if (terms == null || terms.isEmpty()) {
      return List.of();
    }
    if (terms.size() > KEY_TERMS_MAX) {
      violations.add("key_terms acepta hasta " + KEY_TERMS_MAX + " términos");
      return List.of();
    }
    for (int i = 0; i < terms.size(); i++) {
      TeacherKeyTerm term = terms.get(i);
      String path = "key_terms[" + i + "]";
      if (term == null) {
        violations.add(path + ".term es obligatorio");
      } else {
        termText(term.term(), path + ".term", violations);
        synonyms(term.synonyms(), path + ".synonyms", violations);
      }
    }
    return terms.stream().filter(Objects::nonNull).toList();
  }

  private static void synonyms(List<String> synonyms, String path, List<String> violations) {
    if (synonyms.size() > SYNONYMS_MAX) {
      violations.add(path + " acepta hasta " + SYNONYMS_MAX + " sinónimos");
      return;
    }
    for (int j = 0; j < synonyms.size(); j++) {
      termText(synonyms.get(j), path + "[" + j + "]", violations);
    }
  }

  private static void termText(String text, String path, List<String> violations) {
    if (text == null || text.isBlank()) {
      violations.add(path + " es obligatorio");
    } else if (text.strip().length() > KEY_TERM_MAX_CHARS) {
      violations.add(path + " supera los " + KEY_TERM_MAX_CHARS + " caracteres");
    } else if (AnswerTerms.words(text).stream().noneMatch(w -> w.length() >= AnswerTerms.MIN_TERM_LENGTH)) {
      violations.add(path + " necesita una palabra de al menos " + AnswerTerms.MIN_TERM_LENGTH + " letras");
    }
  }
}
