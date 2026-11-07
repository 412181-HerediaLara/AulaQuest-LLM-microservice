package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpBlockType;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Lee el texto de un manual con la estructura grupo, funcionalidad y cinco apartados.
 */
@Component
public class HelpManualParser {

  /** Encabezado de funcionalidad, ej. "12.2 Configurar umbrales". */
  private static final Pattern FEATURE = Pattern.compile("^(\\d{1,3})\\.(\\d{1,3})\\s+(\\S.*)$");

  /** Encabezado numerado, ej. "3. Procedimiento Paso a Paso" o "12. Monitoreo". */
  private static final Pattern NUMBERED = Pattern.compile("^(\\d{1,3})\\.\\s+(\\S.*)$");

  /** Línea que solo es un número de página. */
  private static final Pattern PAGE_NUMBER = Pattern.compile("^(?i:p[áa]gina\\s+)?\\d+(\\s*/\\s*\\d+)?$");

  /** Cierres de oración: la línea siguiente empieza un párrafo nuevo. */
  private static final String TERMINATORS = ".:;?!»”\")";

  /** Prefijo que ya numera un párrafo. */
  private static final Pattern ALREADY_NUMBERED = Pattern.compile("^\\d+\\.\\s.*");

  /** Cantidad de apartados fijos de cada funcionalidad. */
  private static final int BLOCKS_PER_FEATURE = HelpBlockType.values().length;

  /** Línea con su página de origen. */
  private record Line(int page, String text) {
  }

  /** Funcionalidad en construcción. */
  private static final class Draft {
    /** Número del grupo. */
    private final int groupNumber;
    /** Título del grupo. */
    private final String groupTitle;
    /** Clave de la funcionalidad. */
    private final String featureNumber;
    /** Título de la funcionalidad. */
    private final String featureTitle;
    /** Página donde empieza. */
    private final int page;
    /** Líneas por apartado. */
    private final Map<HelpBlockType, List<String>> lines = new EnumMap<>(HelpBlockType.class);

    Draft(int groupNumberParam, String groupTitleParam, String numberParam, String titleParam, int pageParam) {
      this.groupNumber = groupNumberParam;
      this.groupTitle = groupTitleParam;
      this.featureNumber = numberParam;
      this.featureTitle = titleParam;
      this.page = pageParam;
    }
  }

  /**
   * Convierte las páginas extraídas en funcionalidades con sus apartados.
   *
   * @param pages páginas del PDF
   * @return funcionalidades en orden de aparición; vacío si el texto no sigue la estructura
   */
  public List<HelpParsedFeature> parse(List<HelpExtractedPage> pages) {
    List<Line> lines = toLines(pages);
    Map<Integer, String> groupTitles = new HashMap<>();
    List<Draft> drafts = new ArrayList<>();
    Draft current = null;
    HelpBlockType block = null;
    int lastGroup = 0;

    for (Line line : lines) {
      Matcher feature = FEATURE.matcher(line.text());
      Matcher numbered = NUMBERED.matcher(line.text());
      Optional<HelpBlockType> heading = numbered.matches()
          ? HelpBlockType.fromHeading(numbered.group(2)) : Optional.empty();
      if (current != null && heading.isPresent()) {
        block = heading.get();
        current.lines.computeIfAbsent(block, key -> new ArrayList<>());
      } else if (feature.matches()) {
        int group = Integer.parseInt(feature.group(1));
        String title = groupTitles.getOrDefault(group, "Área " + group);
        current = new Draft(group, title, group + "." + feature.group(2), feature.group(3).trim(), line.page());
        drafts.add(current);
        block = null;
      } else if (numbered.matches() && block != HelpBlockType.PROCEDIMIENTO
          && Integer.parseInt(numbered.group(1)) > lastGroup) {
        lastGroup = Integer.parseInt(numbered.group(1));
        groupTitles.put(lastGroup, numbered.group(2).trim());
        current = null;
        block = null;
      } else if (current != null && block != null) {
        current.lines.get(block).add(line.text());
      }
    }
    return drafts.stream().map(this::finish).filter(f -> !f.blocks().isEmpty()).toList();
  }

  private HelpParsedFeature finish(Draft draft) {
    Map<HelpBlockType, String> blocks = new EnumMap<>(HelpBlockType.class);
    for (Map.Entry<HelpBlockType, List<String>> entry : draft.lines.entrySet()) {
      String text = render(entry.getKey(), paragraphs(entry.getValue()));
      if (!text.isBlank() && blocks.size() < BLOCKS_PER_FEATURE) {
        blocks.put(entry.getKey(), text);
      }
    }
    return new HelpParsedFeature(
        draft.groupNumber, draft.groupTitle, draft.featureNumber, draft.featureTitle, draft.page, blocks);
  }

  private List<Line> toLines(List<HelpExtractedPage> pages) {
    List<Line> lines = new ArrayList<>();
    for (HelpExtractedPage page : pages) {
      if (page.text() == null) {
        continue;
      }
      for (String raw : page.text().split("\\R")) {
        String text = raw.strip();
        if (!text.isEmpty() && !PAGE_NUMBER.matcher(text).matches()) {
          lines.add(new Line(page.pageNumber(), text));
        }
      }
    }
    return lines;
  }

  /** Une las líneas cortadas por el ancho de página en párrafos. */
  private List<String> paragraphs(List<String> lines) {
    List<String> result = new ArrayList<>();
    StringBuilder current = new StringBuilder();
    for (String line : lines) {
      if (!current.isEmpty()) {
        char last = current.charAt(current.length() - 1);
        if (TERMINATORS.indexOf(last) >= 0) {
          result.add(current.toString());
          current.setLength(0);
        } else {
          current.append(' ');
        }
      }
      current.append(line);
    }
    if (!current.isEmpty()) {
      result.add(current.toString());
    }
    return result;
  }

  private String render(HelpBlockType type, List<String> paragraphs) {
    if (type != HelpBlockType.PROCEDIMIENTO) {
      return String.join("\n", paragraphs);
    }
    List<String> steps = new ArrayList<>();
    int number = 1;
    for (String paragraph : paragraphs) {
      steps.add(ALREADY_NUMBERED.matcher(paragraph).matches() ? paragraph : number + ". " + paragraph);
      number++;
    }
    return String.join("\n", steps);
  }
}
