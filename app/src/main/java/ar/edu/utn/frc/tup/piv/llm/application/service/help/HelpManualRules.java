package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudienceTitle;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPdfValidationException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPublishReport;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpTitleKey;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Reglas de un manual que valen igual para PDF y Markdown: portada,
 * mensajes de rechazo, qué funcionalidades se publican y el reporte.
 */
final class HelpManualRules {

  /** Código del reporte: sin apartados con contenido. */
  static final String FEATURE_WITHOUT_BLOCKS = "FEATURE_WITHOUT_BLOCKS";

  /** Código del reporte: número repetido. */
  static final String FEATURE_NUMBER_DUPLICATED = "FEATURE_NUMBER_DUPLICATED";

  /** Código del reporte: título repetido. */
  static final String FEATURE_TITLE_DUPLICATED = "FEATURE_TITLE_DUPLICATED";

  /** Código del reporte: ruta de pantalla inválida. */
  static final String ROUTE_INVALID = "ROUTE_INVALID";

  /** Severidad de una funcionalidad que no se publica. */
  static final String SKIPPED = "SKIPPED";

  /** Severidad de un aviso. */
  static final String WARNING = "WARNING";

  /** Máximo de entradas del reporte (tope del contrato OpenAPI). */
  static final int MAX_REPORT_ENTRIES = 300;

  /** Rechazo: la portada no declara una sola audiencia. */
  static final String COVER_MESSAGE = "La portada tiene que declarar una sola audiencia: "
      + "«MANUAL DE AYUDA PARA …» o «MANUAL DE USO DE PLATAFORMA PARA …» "
      + "(estudiantes, docentes, gestores o administradores), antes de la primera línea numerada "
      + "(ej. «1. Área» o «4.2 Título»)";

  /** Primera línea del cuerpo: área («4. Título») o funcionalidad («4.2 Título»). */
  private static final Pattern BODY_START = Pattern.compile("^#*\\s*\\d{1,3}\\.(?:\\d{1,3})?\\s+\\S.*$");

  /** Largo máximo de un título dentro de un mensaje. */
  private static final int MAX_TITLE_IN_MESSAGE = 80;

  private HelpManualRules() {
  }

  /**
   * Portada: el texto anterior a la primera área o funcionalidad numerada.
   *
   * @param lines líneas del manual, en orden
   * @return texto de la portada
   */
  static String coverOf(List<String> lines) {
    StringBuilder cover = new StringBuilder();
    for (String line : lines) {
      if (BODY_START.matcher(line.strip()).matches()) {
        break;
      }
      cover.append(line).append('\n');
    }
    return cover.toString();
  }

  /**
   * Exige que la portada declare una sola audiencia y que sea la elegida.
   *
   * @param cover texto de la portada
   * @param chosen audiencia elegida al subir
   * @throws HelpPdfValidationException sin una sola audiencia o con otra
   */
  static void requireAudience(String cover, HelpAudience chosen) {
    HelpAudience declared = HelpAudienceTitle.declaredIn(cover)
        .orElseThrow(() -> new HelpPdfValidationException(COVER_MESSAGE));
    if (declared != chosen) {
      throw new HelpPdfValidationException("La portada declara la audiencia " + declared + " y elegiste " + chosen);
    }
  }

  /**
   * Exige al menos una funcionalidad publicable; el mensaje cuenta las omitidas.
   *
   * @param manual manual leído
   * @throws HelpPdfValidationException si no tiene ninguna funcionalidad publicable
   */
  static void requirePublishable(HelpParsedManual manual) {
    if (manual.features().isEmpty()) {
      throw new HelpPdfValidationException("El manual no tiene ninguna funcionalidad válida ("
          + manual.report().skippedFeatures() + " omitidas). Cada funcionalidad empieza con un título numerado"
          + " (ej. 4.2 Título) y tiene al menos uno de los apartados: 1. Lógica del Sistema y Reglas de Negocio,"
          + " 2. Ubicación en la Interfaz, 3. Procedimiento Paso a Paso, 4. Resultado Esperado y Estados del"
          + " Sistema, 5. Errores Comunes, Límites y Reversibilidad.");
    }
  }

  /**
   * Arma el reporte: los totales cuentan todo; el detalle, hasta el tope.
   *
   * @param published funcionalidades publicadas
   * @param images imágenes guardadas
   * @param entries omisiones y avisos, en orden del documento
   * @return reporte de publicación
   */
  static HelpPublishReport report(int published, int images, List<HelpPublishReport.Entry> entries) {
    int skipped = (int) entries.stream().filter(entry -> SKIPPED.equals(entry.severity())).count();
    int warnings = entries.size() - skipped;
    return new HelpPublishReport(published, skipped, images, warnings,
        entries.stream().limit(MAX_REPORT_ENTRIES).toList());
  }

  // Decide qué apariciones se publican, con el manual completo:
  // - sin apartados y con su número publicado en otra parte: mención, se ignora;
  // - sin apartados y con un número que no se publica: se omite;
  // - número repetido: gana la de más apartados y, si empatan, la primera;
  // - título repetido entre las ganadoras: mismo criterio.
  // Devuelve una decisión por aparición, en el orden del documento.
  static <T> List<Verdict<T>> select(List<Occurrence<T>> occurrences) {
    Map<String, Integer> byNumber = new HashMap<>();
    for (int i = 0; i < occurrences.size(); i++) {
      if (occurrences.get(i).blocks() > 0) {
        byNumber.merge(occurrences.get(i).number(), i, (first, second) -> better(occurrences, first, second));
      }
    }
    Map<String, Integer> byTitle = new HashMap<>();
    for (int winner : byNumber.values()) {
      byTitle.merge(HelpTitleKey.of(occurrences.get(winner).title()), winner,
          (first, second) -> better(occurrences, first, second));
    }
    Set<String> publishedNumbers = new HashSet<>();
    byTitle.values().forEach(winner -> publishedNumbers.add(occurrences.get(winner).number()));
    List<Verdict<T>> verdicts = new ArrayList<>(occurrences.size());
    for (int i = 0; i < occurrences.size(); i++) {
      Occurrence<T> occurrence = occurrences.get(i);
      verdicts.add(new Verdict<>(occurrence, i, skipOf(occurrences, i, byNumber, byTitle, publishedNumbers)));
    }
    return verdicts;
  }

  // Entrada del reporte si se omite; null si se publica o es una mención.
  private static <T> HelpPublishReport.Entry skipOf(List<Occurrence<T>> occurrences, int index,
      Map<String, Integer> byNumber, Map<String, Integer> byTitle, Set<String> publishedNumbers) {
    Occurrence<T> occurrence = occurrences.get(index);
    if (occurrence.blocks() == 0) {
      return publishedNumbers.contains(occurrence.number()) ? null
          : skip(occurrence, FEATURE_WITHOUT_BLOCKS, "No tiene ningún apartado reconocible con contenido"
              + " (Lógica, Ubicación, Procedimiento, Resultado, Errores)" + at(occurrence));
    }
    int numberIndex = byNumber.get(occurrence.number());
    if (numberIndex != index) {
      Occurrence<T> numberWinner = occurrences.get(numberIndex);
      return skip(occurrence, FEATURE_NUMBER_DUPLICATED, "El número " + occurrence.number() + " está repetido"
          + at(occurrence) + ": se publica la aparición " + where(numberWinner) + reason(numberWinner, occurrence)
          + indexHint(occurrence));
    }
    int titleIndex = byTitle.get(HelpTitleKey.of(occurrence.title()));
    if (titleIndex != index) {
      Occurrence<T> titleWinner = occurrences.get(titleIndex);
      return skip(occurrence, FEATURE_TITLE_DUPLICATED, "El título «" + shorten(occurrence.title())
          + "» está repetido" + at(occurrence) + ": se publica la aparición " + where(titleWinner)
          + reason(titleWinner, occurrence));
    }
    return null;
  }

  // Gana la de más apartados; si empatan, la que aparece primero.
  private static <T> int better(List<Occurrence<T>> occurrences, int first, int second) {
    int earlier = Math.min(first, second);
    int later = Math.max(first, second);
    return occurrences.get(later).blocks() > occurrences.get(earlier).blocks() ? later : earlier;
  }

  private static HelpPublishReport.Entry skip(Occurrence<?> occurrence, String code, String message) {
    return new HelpPublishReport.Entry(SKIPPED, code, occurrence.number(), occurrence.title(), message,
        occurrence.line());
  }

  // En PDF no hay línea: la página va en el mensaje.
  private static String at(Occurrence<?> occurrence) {
    return occurrence.page() == null ? "" : " (página " + occurrence.page() + ")";
  }

  private static String where(Occurrence<?> winner) {
    if (winner.page() != null) {
      return "de la página " + winner.page();
    }
    return winner.line() == null ? "de otra parte del manual" : "de la línea " + winner.line();
  }

  private static String reason(Occurrence<?> winner, Occurrence<?> loser) {
    return winner.blocks() > loser.blocks() ? ", que tiene más apartados" : ", que aparece primero";
  }

  // En PDF, una entrada del índice con el título partido parece una guía.
  private static String indexHint(Occurrence<?> occurrence) {
    return occurrence.page() == null ? ""
        : ". Si es una entrada del índice, revisá que su título no quede cortado en dos líneas";
  }

  private static String shorten(String title) {
    return title.length() <= MAX_TITLE_IN_MESSAGE ? title : title.substring(0, MAX_TITLE_IN_MESSAGE) + "…";
  }

  // Una aparición de una funcionalidad: número N.M, título, cantidad de
  // apartados con contenido, línea del encabezado (Markdown; null si no se
  // conoce), página donde empieza (PDF; null en Markdown) y lo que el lector
  // necesita para publicarla.
  record Occurrence<T>(String number, String title, int blocks, Integer line, Integer page, T source) { }

  /**
   * Decisión sobre una aparición.
   *
   * @param occurrence aparición
   * @param index posición en el documento
   * @param skipped entrada del reporte si se omite; null si se publica o se ignora
   * @param <T> tipo de {@code source}
   */
  record Verdict<T>(Occurrence<T> occurrence, int index, HelpPublishReport.Entry skipped) {

    /** @return true si la aparición se publica */
    boolean published() {
      return skipped == null && occurrence.blocks() > 0;
    }
  }
}
