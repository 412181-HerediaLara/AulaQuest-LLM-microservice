package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.context;

import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotDelimiter;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

// Contexto del curso que recibe el copiloto en un turno: datos, no texto de
// prompt; el motor lo serializa con toPromptBlocks(). Componentes:
// courseCohortId (clave de partición); materials (fragmentos del RAG,
// truncados); materialsAvailable (hay material y el RAG respondió);
// materialsTruncated (se recortó algo); rubric (dimensiones vigentes); skills
// (solo lectura); statement (enunciado sin solución; null si no es desafío);
// catalog y catalogTruncated (skills elegibles, sin Markdown; si se recortó).
public record CopilotContext(
    UUID courseCohortId,
    List<MaterialFragment> materials,
    boolean materialsAvailable,
    boolean materialsTruncated,
    List<RubricDimensionView> rubric,
    List<SkillView> skills,
    String statement,
    List<CatalogSkill> catalog,
    boolean catalogTruncated) {
  /** Tamaño inicial del texto de un bloque. */
  private static final int BODY_SIZE_HINT = 512;

  /** Copia defensiva de las listas. */
  public CopilotContext {
    materials = List.copyOf(materials);
    rubric = List.copyOf(rubric);
    skills = List.copyOf(skills);
    catalog = List.copyOf(catalog);
  }

  /** @return si hay una calibración activa con dimensiones */
  public boolean rubricAvailable() {
    return !rubric.isEmpty();
  }

  /**
   * Un fragmento recuperado.
   * @param documentName documento de origen
   * @param text texto del fragmento, ya truncado
   */
  public record MaterialFragment(String documentName, String text) { }

  /**
   * Una dimensión de la rúbrica vigente.
   * @param key clave de la dimensión
   * @param label nombre visible
   * @param criterion criterio de la dimensión
   * @param weight peso
   */
  public record RubricDimensionView(String key, String label, String criterion, BigDecimal weight) { }

  /**
   * Una skill vigente.
   * @param key clave de la skill
   * @param name nombre visible
   * @param markdown contenido, ya truncado
   */
  public record SkillView(String key, String name, String markdown) { }

  /**
   * Una skill del catálogo que el docente puede elegir. Sin Markdown.
   * @param key clave de la skill
   * @param name nombre visible
   * @param description descripción corta
   * @param tags etiquetas
   */
  public record CatalogSkill(String key, String name, String description, List<String> tags) {

    /** Copia defensiva de las etiquetas. */
    public CatalogSkill {
      tags = List.copyOf(Objects.requireNonNullElse(tags, List.of()));
    }
  }

  /**
   * Bloques del prompt, cada uno ya delimitado con las etiquetas de
   * copiloto-prompt-v1.md §2. El bloque de contexto del curso va siempre,
   * aunque diga que no hay materiales. Los de rúbrica y enunciado solo si
   * existen.
   * @return los bloques en orden: contexto del curso, rúbrica vigente,
   * catálogo de skills y enunciado del desafío
   */
  public List<String> toPromptBlocks() {
    var blocks = new ArrayList<String>();
    blocks.add(CopilotDelimiter.block("contexto_curso", courseBody()));
    if (rubricAvailable()) {
      blocks.add(CopilotDelimiter.block("rubrica_vigente", rubricBody()));
    }
    if (!catalog.isEmpty()) {
      blocks.add(CopilotDelimiter.block("catalogo_skills", catalogBody()));
    }
    if (statement != null && !statement.isBlank()) {
      blocks.add(CopilotDelimiter.block("enunciado_desafio", statement));
    }
    return List.copyOf(blocks);
  }

  private String courseBody() {
    var body = new StringBuilder(BODY_SIZE_HINT);
    if (!materialsAvailable) {
      body.append("Materiales: no hay material indexado del curso o no se pudo consultar."
          + " La conversación sigue sin ellos.\n");
    } else if (materials.isEmpty()) {
      body.append("Materiales: no hay fragmentos relevantes para el enfoque actual.\n");
    } else {
      body.append("Materiales del programa (fragmentos recuperados):\n");
      for (MaterialFragment fragment : materials) {
        body.append('[').append(fragment.documentName()).append("]\n")
            .append(fragment.text()).append("\n---\n");
      }
    }
    if (materialsTruncated) {
      body.append("(Se recortó parte del material para entrar en el límite.)\n");
    }
    if (skills.isEmpty()) {
      body.append("Skills vigentes: ninguna.\n");
    } else {
      body.append("Skills vigentes:\n");
      for (SkillView skill : skills) {
        body.append("- ").append(skill.name()).append(" (").append(skill.key()).append("):\n")
            .append(skill.markdown()).append('\n');
      }
    }
    return body.toString();
  }

  private String catalogBody() {
    var body = new StringBuilder(BODY_SIZE_HINT);
    body.append("Skills del catálogo que el docente puede elegir (clave | nombre | descripción | etiquetas):\n");
    for (CatalogSkill skill : catalog) {
      body.append("- ").append(skill.key()).append(" | ").append(skill.name()).append(" | ")
          .append(skill.description() == null ? "" : skill.description()).append(" | ")
          .append(String.join(", ", skill.tags())).append('\n');
    }
    if (catalogTruncated) {
      body.append("(El catálogo tiene más skills; solo se listan las primeras.)\n");
    }
    return body.toString();
  }

  private String rubricBody() {
    var body = new StringBuilder(BODY_SIZE_HINT);
    for (RubricDimensionView dimension : rubric) {
      body.append("- ").append(dimension.key()).append(" (").append(dimension.label())
          .append("), peso ").append(dimension.weight()).append(": ")
          .append(dimension.criterion()).append('\n');
    }
    return body.toString();
  }
}
