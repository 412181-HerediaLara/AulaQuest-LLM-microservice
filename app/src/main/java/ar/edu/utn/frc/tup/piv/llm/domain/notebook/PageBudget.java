package ar.edu.utn.frc.tup.piv.llm.domain.notebook;

import java.util.ArrayList;
import java.util.List;

/** Reparto de las hojas de un PDF entre sus secciones (SDD 22, §5.5 y Q9):
 * cuántas palabras escribe cada sección según su profundidad, en cuántos tramos
 * se pide al modelo y cuántas interacciones cuesta. Las hojas son aproximadas:
 * nunca se rellena para llegar. */
public final class PageBudget {
  /** Hojas que cuestan una interacción (D12). */
  public static final int PAGES_PER_INTERACTION = 2;
  /** Hojas que escribe el modelo como mucho en un llamado (Q9). */
  public static final double PAGES_PER_CALL = 1.5;
  /** Palabras mínimas de una sección, aunque el reparto dé menos. */
  private static final int MIN_SECTION_WORDS = 60;
  /** Parte de la primera hoja que ocupa el título cuando no hay portada. */
  private static final double TITLE_SHARE = 0.15;

  private PageBudget() { }

  /** @param pages hojas pedidas
   * @return interacciones que cuesta el PDF: una cada dos hojas, al menos una */
  public static int interactions(int pages) {
    return Math.max(1, (pages + PAGES_PER_INTERACTION - 1) / PAGES_PER_INTERACTION);
  }

  /** Lo que escribe una sección.
   * @param words palabras pedidas
   * @param parts en cuántos llamados al modelo se escribe */
  public record SectionBudget(int words, int parts) { }

  /** @param plan secciones y su profundidad
   * @param config hojas, letra, portada e índice
   * @return las palabras y los tramos de cada sección, en el orden del plan */
  public static List<SectionBudget> split(SummaryPlan plan, PdfConfig config) {
    double contentPages = config.pages() - (config.cover() ? 1 : 0) - (config.toc() ? 1 : 0);
    if (!config.cover()) {
      contentPages -= TITLE_SHARE;
    }
    contentPages = Math.max(contentPages, TITLE_SHARE);
    int totalWords = (int) Math.round(contentPages * config.fontSize().wordsPerPage());
    int weights = plan.sections().stream().mapToInt(section -> section.depth().weight()).sum();
    int wordsPerCall = (int) Math.round(PAGES_PER_CALL * config.fontSize().wordsPerPage());
    List<SectionBudget> budgets = new ArrayList<>(plan.sections().size());
    for (SummaryPlan.Section section : plan.sections()) {
      int words = Math.max(MIN_SECTION_WORDS, totalWords * section.depth().weight() / weights);
      int parts = Math.max(1, (words + wordsPerCall - 1) / wordsPerCall);
      budgets.add(new SectionBudget(words, parts));
    }
    return List.copyOf(budgets);
  }

  /** @param budgets reparto de las secciones
   * @return llamados al modelo que hace el PDF, sin contar una condensación */
  public static int calls(List<SectionBudget> budgets) {
    return budgets.stream().mapToInt(SectionBudget::parts).sum();
  }
}
