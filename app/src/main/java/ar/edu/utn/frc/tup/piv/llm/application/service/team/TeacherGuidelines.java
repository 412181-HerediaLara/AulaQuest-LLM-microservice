package ar.edu.utn.frc.tup.piv.llm.application.service.team;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorRulesPort.FrozenRule;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.UntrustedText;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.ArbiterRule;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Las pautas numeradas del docente ({@code D1.}, {@code D2.}…) que viajan dentro de las
 * skills del perfil efectivo compilado, puestas como una sección legible del prompt de A,
 * B y el árbitro, una por línea y con su id, junto con las reglas aprobadas del docente.
 * El perfil sigue yendo para la trazabilidad, pero sin repetir las pautas en JSON. */
public final class TeacherGuidelines {
  /** Encabezado de la sección. */
  static final String HEADING = "\nPAUTAS DEL DOCENTE (mandan sobre el criterio por defecto; cada una tiene un id"
      + " citable, aplicalas cuando correspondan):\n";
  /** Reemplazo del texto de una skill cuyas pautas ya están en la sección. */
  static final String MOVED = "(las pautas de esta skill están en PAUTAS DEL DOCENTE)";
  /** Una pauta numerada: id y texto. */
  private static final Pattern LINE = Pattern.compile("^\\s*(?:[-*]\\s*)?(?:\\*\\*)?(D\\d{1,3})\\.\\s*(?:\\*\\*)?\\s*(.+)$");
  /** Parser compartido. */
  private static final ObjectMapper JSON = new ObjectMapper();

  private TeacherGuidelines() { }

  /** Una pauta del docente.
   * @param id id citable (D1…)
   * @param text enunciado */
  public record Guideline(String id, String text) { }

  /** Las pautas y el perfil sin ellas.
   * @param guidelines pautas, en el orden del perfil, sin repetir id
   * @param profile el perfil efectivo con las skills ya volcadas a las pautas sin su texto; igual al recibido
   *     si no hay pautas o no se pudo leer */
  public record Extracted(List<Guideline> guidelines, String profile) { }

  /** @param effectiveProfile perfil efectivo compilado (JSON), o nulo
   * @return las pautas numeradas de sus skills y el perfil sin el texto de las skills que quedaron todas en pautas */
  public static Extracted from(String effectiveProfile) {
    if (effectiveProfile == null || effectiveProfile.isBlank()) {
      return new Extracted(List.of(), effectiveProfile);
    }
    try {
      JsonNode root = JSON.readTree(effectiveProfile);
      JsonNode skills = root.path("profile").path("skills");
      if (!skills.isArray()) {
        return new Extracted(List.of(), effectiveProfile);
      }
      Map<String, Guideline> found = new LinkedHashMap<>();
      boolean changed = false;
      for (JsonNode skill : skills) {
        String markdown = skill.path("contentMarkdown").asText("");
        List<Guideline> own = new ArrayList<>();
        boolean leftover = false;
        for (String line : markdown.split("\n")) {
          Matcher match = LINE.matcher(line);
          if (match.matches()) {
            own.add(new Guideline(match.group(1), match.group(2).strip()));
          } else if (!line.isBlank() && !line.stripLeading().startsWith("#")) {
            leftover = true;
          }
        }
        own.forEach(guideline -> found.putIfAbsent(guideline.id(), guideline));
        if (!own.isEmpty() && !leftover) {
          ((ObjectNode) skill).put("contentMarkdown", MOVED);
          changed = true;
        }
      }
      return new Extracted(List.copyOf(found.values()), changed ? JSON.writeValueAsString(root) : effectiveProfile);
    } catch (JsonProcessingException | ClassCastException unreadable) {
      return new Extracted(List.of(), effectiveProfile);
    }
  }

  /** @param guidelines pautas del docente
   * @param frozen reglas aprobadas del docente de la corrida
   * @return la sección con una regla por línea (pautas primero y reglas aprobadas con su id {@code docente:…});
   *     vacía si no hay ninguna */
  public static String section(List<Guideline> guidelines, List<FrozenRule> frozen) {
    if (guidelines.isEmpty()) {
      return TeacherRulesSection.of(frozen);
    }
    StringBuilder lines = new StringBuilder();
    guidelines.forEach(guideline -> lines.append("- [").append(guideline.id()).append("] ")
        .append(guideline.text().replaceAll("\\s+", " ")).append('\n'));
    if (frozen != null) {
      for (FrozenRule rule : frozen) {
        lines.append("- [").append(TeacherRulesSection.ID_PREFIX).append(rule.id()).append(']');
        if (rule.dimension() != null && !rule.dimension().isBlank()) {
          lines.append(" (").append(rule.dimension().strip().toLowerCase(Locale.ROOT)).append(')');
        }
        lines.append(' ').append(rule.criterion().strip().replaceAll("\\s+", " ")).append('\n');
      }
    }
    return HEADING + UntrustedText.teacherPrompt(lines.toString()) + '\n';
  }

  /** @param guidelines pautas del docente
   * @return las mismas pautas como reglas que el árbitro puede citar, aplicables a todas las dimensiones */
  public static List<ArbiterRule> arbiterRules(List<Guideline> guidelines) {
    return guidelines.stream().map(guideline -> new ArbiterRule(guideline.id(), null, guideline.text())).toList();
  }
}
