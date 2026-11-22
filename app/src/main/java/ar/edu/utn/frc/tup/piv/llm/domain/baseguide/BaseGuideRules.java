package ar.edu.utn.frc.tup.piv.llm.domain.baseguide;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Las reglas con id de una guía base. Una regla empieza en una línea
 * {@code **P1. Título.**} (piso) o {@code **A1. Título.**} (criterio por defecto)
 * y llega hasta la siguiente regla o el siguiente encabezado. */
public final class BaseGuideRules {
  /** Prefijo de los ids del piso, que ningún docente puede pisar. */
  public static final char FLOOR_PREFIX = 'P';
  /** Inicio de una regla: id y punto. */
  private static final Pattern START = Pattern.compile("^\\*\\*([PA]\\d+)\\.");

  private BaseGuideRules() { }

  /** Una regla citable.
   * @param id identificador citable (P1, A4…)
   * @param text enunciado completo de la regla
   * @param floor si pertenece al piso */
  public record Rule(String id, String text, boolean floor) { }

  /**
   * @param guide texto de la guía
   * @return las reglas con id, en el orden del texto; un id repetido
   *     conserva la primera
   */
  public static List<Rule> of(String guide) {
    Map<String, List<String>> blocks = new LinkedHashMap<>();
    List<String> sink = new ArrayList<>();
    List<String> current = sink;
    for (String line : BaseGuideHash.normalize(guide).split("\n", -1)) {
      Matcher start = START.matcher(line);
      if (start.find()) {
        current = blocks.computeIfAbsent(start.group(1), id -> emptyBlock());
        if (!current.isEmpty()) {
          current = sink;
        }
      } else if (line.startsWith("#") || "---".equals(line.strip())) {
        current = sink;
      }
      current.add(line);
    }
    return blocks.entrySet().stream().map(BaseGuideRules::ruleOf).toList();
  }

  private static List<String> emptyBlock() {
    return new ArrayList<>();
  }

  private static Rule ruleOf(Map.Entry<String, List<String>> block) {
    return new Rule(block.getKey(), String.join("\n", block.getValue()).strip(),
        block.getKey().charAt(0) == FLOOR_PREFIX);
  }

  /** @param guide texto de la guía
   * @return las reglas del piso por id, con el espacio en blanco colapsado */
  public static Map<String, String> floorOf(String guide) {
    Map<String, String> floor = new LinkedHashMap<>();
    of(guide).stream().filter(Rule::floor)
        .forEach(rule -> floor.put(rule.id(), rule.text().replaceAll("\\s+", " ")));
    return floor;
  }

  /** @param before guía anterior
   * @param after guía nueva
   * @return si las reglas del piso difieren (cambió, se quitó o se agregó alguna) */
  public static boolean floorChanged(String before, String after) {
    return !floorOf(before).equals(floorOf(after));
  }
}
