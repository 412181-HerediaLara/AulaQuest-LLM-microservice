package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAppRoute;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpBlockType;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpInvalidRouteException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Recorre las líneas de un manual y arma las funcionalidades con sus apartados. */
final class HelpManualWalker {

  /** Encabezado de funcionalidad, ej. "12.2 Configurar umbrales". */
  static final Pattern FEATURE = Pattern.compile("^(\\d{1,3})\\.(\\d{1,3})\\s+(\\S.*)$");

  /** Ruta de pantalla embebida (puede ser null). */
  private static final Pattern ROUTE = Pattern.compile("(?i)^ruta\\s*:\\s*(.*)$");

  /** Encabezado numerado: un apartado ("3. Procedimiento") o un grupo. */
  private static final Pattern NUMBERED = Pattern.compile("^(\\d{1,3})\\.\\s+(\\S.*)$");

  /** Grupo de la expresión que captura el título de la funcionalidad. */
  private static final int TITLE_GROUP = 3;

  /** Líneas de continuación admitidas en un título de grupo partido. */
  private static final int MAX_EXTRA_TITLE_LINES = 2;

  /** Funcionalidades leídas, en orden. */
  private final List<HelpManualDraft> drafts = new ArrayList<>();
  /** Títulos de grupo vistos. */
  private final Map<Integer, String> groupTitles = new HashMap<>();
  /** Funcionalidad abierta. */
  private Optional<HelpManualDraft> current = Optional.empty();
  /** Apartado abierto. */
  private Optional<HelpBlockType> block = Optional.empty();

  private HelpManualWalker() {
    // Se usa solo desde walk.
  }

  static List<HelpManualDraft> walk(List<HelpManualLine> lines) {
    HelpManualWalker walker = new HelpManualWalker();
    int index = 0;
    while (index < lines.size()) {
      index += 1 + walker.consume(lines, index);
    }
    return walker.drafts;
  }

  // Devuelve cuántas líneas siguientes consumió (título de grupo partido).
  private int consume(List<HelpManualLine> lines, int index) {
    HelpManualLine line = lines.get(index);
    Matcher numbered = NUMBERED.matcher(line.text());
    boolean isNumbered = numbered.matches();
    Optional<HelpBlockType> heading = isNumbered ? headingOf(numbered) : Optional.empty();
    if (current.isPresent() && heading.isPresent()) {
      openBlock(heading.get());
      return 0;
    }
    Matcher feature = FEATURE.matcher(line.text());
    if (feature.matches()) {
      openFeature(feature, line.page());
      return 0;
    }
    int groupExtra = isNumbered && !inProcedure() ? groupTitleExtraLines(lines, index, numbered) : -1;
    if (groupExtra >= 0) {
      openGroup(lines, index, numbered, groupExtra);
      return groupExtra;
    }
    current.ifPresent(draft -> addToFeature(draft, line));
    return 0;
  }

  private Optional<HelpBlockType> headingOf(Matcher numbered) {
    return HelpBlockType.fromHeading(numbered.group(2)).filter(type -> isNextHeading(type, numbered.group(1)));
  }

  // Un apartado abre si su número es el suyo (1 a 5) y avanza sobre el abierto.
  // Un paso "3. Resultado de..." dentro de Procedimiento no lo corta.
  private boolean isNextHeading(HelpBlockType type, String number) {
    int position = type.ordinal() + 1;
    return number.equals(String.valueOf(position)) && block.map(open -> position > open.ordinal() + 1).orElse(true);
  }

  private void openBlock(HelpBlockType type) {
    block = Optional.of(type);
    current.ifPresent(draft -> draft.openBlock(type));
  }

  private void addToFeature(HelpManualDraft draft, HelpManualLine line) {
    String text = line.text();
    if (block.isPresent()) {
      draft.addLine(block.get(), text);
    } else if (!embeddedRoute(draft, line) && draft.continuesTitle(text)) {
      draft.appendTitle(text);
    }
  }

  // Guarda la ruta embebida ("Ruta: /admin/x") y dice si la línea lo era.
  // Una ruta inválida deja la funcionalidad sin ruta y queda como aviso,
  // con la página de la línea de la ruta (la guía puede empezar antes).
  private static boolean embeddedRoute(HelpManualDraft draft, HelpManualLine line) {
    Matcher matcher = ROUTE.matcher(line.text());
    if (!matcher.matches()) {
      return false;
    }
    String value = matcher.group(1).trim();
    try {
      draft.setRoute(new HelpAppRoute(value).value());
    } catch (HelpInvalidRouteException e) {
      draft.warnInvalidRoute(value, line.page());
    }
    return true;
  }

  private void openGroup(List<HelpManualLine> lines, int index, Matcher numbered, int extra) {
    StringBuilder title = new StringBuilder(numbered.group(2).trim());
    for (int offset = 1; offset <= extra; offset++) {
      title.append(' ').append(lines.get(index + offset).text());
    }
    groupTitles.put(Integer.parseInt(numbered.group(1)), title.toString());
    current = Optional.empty();
    block = Optional.empty();
  }

  private void openFeature(Matcher feature, int page) {
    int group = Integer.parseInt(feature.group(1));
    String groupTitle = groupTitles.getOrDefault(group, "Área " + group);
    HelpManualDraft draft = new HelpManualDraft(
        group, groupTitle, group + "." + feature.group(2), feature.group(TITLE_GROUP).trim(), page);
    drafts.add(draft);
    current = Optional.of(draft);
    block = Optional.empty();
  }

  private boolean inProcedure() {
    return block.filter(type -> type == HelpBlockType.PROCEDIMIENTO).isPresent();
  }

  // Un grupo lo sigue una funcionalidad del mismo grupo ("13." y "13.1 ...").
  // Su título puede partirse en hasta dos líneas más. Devuelve cuántas
  // siguen, o -1 si no abre un grupo.
  private static int groupTitleExtraLines(List<HelpManualLine> lines, int index, Matcher numbered) {
    for (int extra = 0; extra <= MAX_EXTRA_TITLE_LINES && index + 1 + extra < lines.size(); extra++) {
      String next = lines.get(index + 1 + extra).text();
      Matcher candidate = FEATURE.matcher(next);
      if (candidate.matches()) {
        return candidate.group(1).equals(numbered.group(1)) ? extra : -1;
      }
      if (NUMBERED.matcher(next).matches()) {
        return -1;
      }
    }
    return -1;
  }
}
