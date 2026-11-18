package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleSkill;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricBundleV2;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillPromptSection;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Lee las skills de un bundle de esquema 2: referencias al catálogo o skills
 * en línea, con el tope por skill y el tope de la suma en línea. */
final class BundleSkillsReader {
  /** Campo con la clave de una skill del catálogo. */
  private static final String KEY = "key";
  /** Campo con el nombre de una skill en línea. */
  private static final String NAME = "name";
  /** Campo con el markdown de una skill en línea. */
  private static final String MARKDOWN = "markdown";
  /** Campos de una referencia al catálogo. */
  static final Set<String> CATALOG_FIELDS = Set.of(KEY);
  /** Campos de una skill en línea. */
  static final Set<String> INLINE_FIELDS = Set.of(NAME, MARKDOWN);
  /** Largo máximo de la clave de una skill del catálogo. */
  static final int MAX_SKILL_KEY = 120;
  /** Largo máximo del nombre de una skill en línea. */
  static final int MAX_SKILL_NAME = 120;
  /** Una skill trae las dos formas o ninguna. */
  static final String SKILL_SHAPE = "SKILL_SHAPE";
  /** Ruta de la lista de skills. */
  private static final String SKILLS_PATH = "/skills";
  /** Suma de markdown de skills en línea por encima del tope. */
  private static final int MAX_SKILLS_MARKDOWN = RubricBundleV2.MAX_SKILLS_MARKDOWN;

  private BundleSkillsReader() {
  }

  /** @param node valor de {@code skills}, o null si la clave no vino
   * @return si el bundle trajo la clave (una lista vacía cuenta como traída) */
  static boolean given(JsonNode node) {
    return node != null && !node.isNull();
  }

  /** @param issues acumulador de errores y avisos del bundle
   * @param node lista de skills del bundle, o null
   * @return las skills válidas, en orden */
  static List<BundleSkill> read(BundleIssues issues, JsonNode node) {
    List<BundleSkill> skills = new ArrayList<>();
    if (node == null || node.isNull()) {
      return skills;
    }
    if (!node.isArray()) {
      issues.error(SKILLS_PATH, BundleReader.INVALID_TYPE, "Tiene que ser una lista");
      return skills;
    }
    int inlineChars = 0;
    for (int i = 0; i < node.size(); i++) {
      String path = BundleIssues.pointer(SKILLS_PATH, String.valueOf(i));
      inlineChars += readItem(issues, path, node.get(i), skills);
    }
    if (inlineChars > MAX_SKILLS_MARKDOWN) {
      issues.error(SKILLS_PATH, BundleReader.OUT_OF_RANGE, "Las skills en línea suman " + inlineChars
          + " caracteres de markdown; el máximo es " + MAX_SKILLS_MARKDOWN);
    }
    return skills;
  }

  /** @param issues acumulador de errores del bundle
   * @param path ruta de la skill
   * @param item skill a leer
   * @param skills destino de la skill si es válida
   * @return caracteres de markdown en línea que aporta la skill */
  private static int readItem(BundleIssues issues, String path, JsonNode item, List<BundleSkill> skills) {
    if (!item.isObject()) {
      issues.error(path, BundleReader.INVALID_TYPE, "Cada skill tiene que ser un objeto");
      return 0;
    }
    boolean catalog = item.has(KEY);
    boolean inline = item.has(NAME) || item.has(MARKDOWN);
    if (catalog == inline) {
      issues.error(path, SKILL_SHAPE, shapeMessage(catalog));
      return 0;
    }
    if (catalog) {
      readCatalog(issues, path, item, skills);
      return 0;
    }
    return readInline(issues, path, item, skills);
  }

  private static String shapeMessage(boolean catalog) {
    return catalog
        ? "La skill trae 'key' y además 'name' o 'markdown': dejá 'key' (catálogo) o 'name' y 'markdown' (en línea)"
        : "La skill no trae 'key' ni 'name' y 'markdown': poné una referencia al catálogo o una skill en línea";
  }

  private static void readCatalog(BundleIssues issues, String path, JsonNode item, List<BundleSkill> skills) {
    issues.object(path, item, CATALOG_FIELDS);
    String key = issues.requiredText(item.get(KEY), path + "/key", MAX_SKILL_KEY);
    if (key != null) {
      skills.add(new BundleSkill.CatalogRef(key));
    }
  }

  private static int readInline(BundleIssues issues, String path, JsonNode item, List<BundleSkill> skills) {
    issues.object(path, item, INLINE_FIELDS);
    JsonNode markdownNode = item.get(MARKDOWN);
    int chars = markdownNode != null && markdownNode.isTextual() ? markdownNode.asText().length() : 0;
    String name = issues.requiredText(item.get(NAME), path + "/name", MAX_SKILL_NAME);
    String markdown = skillMarkdown(issues, path, name, markdownNode);
    if (name != null && markdown != null) {
      skills.add(new BundleSkill.Inline(name, markdown));
    }
    return chars;
  }

  /** Una skill en línea que supera el tope por skill se rechaza.
   * @param issues acumulador de errores del bundle
   * @param path ruta de la skill
   * @param name nombre ya validado, o null si no vino
   * @param markdownNode Markdown de la skill, o null
   * @return el Markdown si entra; null si falta o no entra */
  private static String skillMarkdown(BundleIssues issues, String path, String name,
      JsonNode markdownNode) {
    if (markdownNode != null && markdownNode.isTextual()) {
      int chars = SkillPromptSection.skillChars(markdownNode.asText());
      if (chars > RubricBundleV2.MAX_SKILL_MARKDOWN) {
        issues.error(path + "/markdown", BundleReader.TOO_LONG, "La skill "
            + (name == null ? "sin nombre" : name) + " tiene " + chars
            + " caracteres; el máximo es " + RubricBundleV2.MAX_SKILL_MARKDOWN);
        return null;
      }
    }
    return issues.requiredText(markdownNode, path + "/markdown", RubricBundleV2.MAX_SKILL_MARKDOWN);
  }
}
