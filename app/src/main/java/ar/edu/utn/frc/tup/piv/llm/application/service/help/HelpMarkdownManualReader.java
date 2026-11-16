package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.application.service.help.HelpImageInspector.Inspection;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAppRoute;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudienceTitle;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpBlockType;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpHighlightZone;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpImageContent;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpInvalidRouteException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPdfValidationException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPublishReport;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpStepDetail;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpStepImage;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpTitleKey;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.commonmark.node.AbstractVisitor;
import org.commonmark.node.BulletList;
import org.commonmark.node.Code;
import org.commonmark.node.Document;
import org.commonmark.node.HardLineBreak;
import org.commonmark.node.Heading;
import org.commonmark.node.HtmlInline;
import org.commonmark.node.Image;
import org.commonmark.node.ListItem;
import org.commonmark.node.Node;
import org.commonmark.node.OrderedList;
import org.commonmark.node.Paragraph;
import org.commonmark.node.SoftLineBreak;
import org.commonmark.node.SourceSpan;
import org.commonmark.node.StrongEmphasis;
import org.commonmark.node.Text;
import org.commonmark.parser.IncludeSourceSpans;
import org.commonmark.parser.Parser;
import org.springframework.stereotype.Component;

/**
 * Lee el Markdown canónico de un manual (contrato help-manual-package §2).
 * Produce lo mismo que el lector de PDF: funcionalidades con el texto de
 * cada apartado ({@code Etiqueta: texto}, {@code 1. paso},
 * {@code    - sub-ítem}, sin marcas), más los detalles de paso (imagen,
 * zonas y negrita) y el reporte por funcionalidad.
 */
@Component
public class HelpMarkdownManualReader {

  /** Código del reporte: sin número N.M. */
  public static final String FEATURE_NUMBER_INVALID =
      "FEATURE_NUMBER_INVALID";

  /** Código del reporte: sin apartados reconocibles. */
  public static final String FEATURE_WITHOUT_BLOCKS =
      "FEATURE_WITHOUT_BLOCKS";

  /** Código del reporte: número repetido. */
  public static final String FEATURE_NUMBER_DUPLICATED =
      "FEATURE_NUMBER_DUPLICATED";

  /** Código del reporte: título repetido. */
  public static final String FEATURE_TITLE_DUPLICATED =
      "FEATURE_TITLE_DUPLICATED";

  /** Severidad de una funcionalidad que no se publica. */
  private static final String SKIPPED = "SKIPPED";

  /** Severidad de un aviso. */
  private static final String WARNING = "WARNING";

  /** Parser de CommonMark con la posición de cada bloque. */
  private static final Parser PARSER = Parser.builder()
      .includeSourceSpans(IncludeSourceSpans.BLOCKS).build();

  /** Encabezado de área: «1. Título». */
  private static final Pattern AREA =
      Pattern.compile("^(\\d{1,3})\\.\\s+(\\S.*)$");

  /** Número delante del título de un apartado. */
  private static final Pattern BLOCK_NUMBER =
      Pattern.compile("^\\d{1,3}\\.\\s*(.*)$");

  /** Ruta de pantalla entre la funcionalidad y el primer apartado. */
  private static final Pattern ROUTE =
      Pattern.compile("(?i)^ruta\\s*:\\s*(.*)$");

  /** Espacios, incluido el no cortante. */
  private static final Pattern BLANKS = Pattern.compile("[\\s\\u00A0]+");

  /** Aviso de una imagen que no corresponde a ningún paso. */
  private static final String OUTSIDE_MESSAGE = "La imagen está fuera de "
      + "«Ubicación» y «Paso a paso», o no tiene un paso al que unirse: "
      + "se ignora";

  /** Nivel de encabezado de un área. */
  private static final int AREA_LEVEL = 1;

  /** Nivel de encabezado de una funcionalidad. */
  private static final int FEATURE_LEVEL = 2;

  /** Nivel de encabezado de un apartado. */
  private static final int BLOCK_LEVEL = 3;

  /** Grupo de la expresión de funcionalidad con el título. */
  private static final int TITLE_GROUP = 3;

  /** Largo máximo del texto alternativo (columna de 300). */
  private static final int MAX_ALT = 300;

  /** Máximo de entradas del reporte (tope del contrato OpenAPI). */
  private static final int MAX_REPORT_ENTRIES = 300;

  /** Sangría de los sub-ítems de un paso. */
  private static final String SUB_ITEM = "   - ";

  /** Sin estado: se usa una instancia para todos los paquetes. */
  HelpMarkdownManualReader() {
    // Sin colaboradores.
  }

  /**
   * @param markdown texto del manual
   * @return audiencia de la primera línea; vacío si no declara una sola
   */
  public static Optional<HelpAudience> coverAudience(String markdown) {
    return markdown == null ? Optional.empty()
        : markdown.lines().filter(line -> !line.isBlank()).findFirst()
            .flatMap(HelpAudienceTitle::declaredInCover);
  }

  /**
   * @param pkg paquete ya validado por {@link HelpManualPackageReader}
   * @param expected audiencia que eligió quien sube el manual
   * @return funcionalidades, detalles de paso, reporte e imágenes
   * @throws HelpPdfValidationException si la portada no declara la
   *     audiencia elegida o no hay ninguna funcionalidad válida (400)
   */
  public Result read(HelpManualPackage pkg, HelpAudience expected) {
    String markdown = pkg.markdown().replace("\r\n", "\n").replace('\r', '\n');
    HelpAudience declared = coverAudience(markdown)
        .orElseThrow(() -> new HelpPdfValidationException(
            "La portada del manual tiene que declarar una sola audiencia: "
                + "«MANUAL DE AYUDA PARA …» o "
                + "«MANUAL DE USO DE PLATAFORMA PARA …»"));
    if (declared != expected) {
      throw new HelpPdfValidationException("La portada declara la audiencia "
          + declared + " y elegiste " + expected);
    }
    Document document = (Document) PARSER.parse(markdown);
    Run run = new Run(pkg.images(), referencedImages(document));
    run.walk(document);
    if (run.published() == 0) {
      throw new HelpPdfValidationException(
          "El manual no tiene ninguna funcionalidad válida ("
              + run.skipped() + " omitidas)");
    }
    return run.result();
  }

  private static Set<String> referencedImages(Document document) {
    Set<String> destinations = new HashSet<>();
    document.accept(new AbstractVisitor() {
      @Override
      public void visit(Image image) {
        destinations.add(image.getDestination());
      }
    });
    return destinations;
  }

  private static Integer lineOf(Node node) {
    List<SourceSpan> spans = node.getSourceSpans();
    return spans.isEmpty() ? null : spans.get(0).getLineIndex() + 1;
  }

  private static String collapse(CharSequence text) {
    return BLANKS.matcher(text).replaceAll(" ").strip();
  }

  /**
   * Lo que sale de leer un paquete.
   *
   * @param parsed funcionalidades, detalles de paso y reporte
   * @param images contenido de las imágenes usadas, sin repetir
   */
  public record Result(HelpParsedManual parsed,
      List<HelpImageContent> images) {
  }

  /**
   * Imagen de un párrafo con su línea en el Markdown.
   *
   * @param image nodo de la imagen
   * @param line línea (null si no se conoce)
   */
  private record Pic(Image image, Integer line) {
  }

  /**
   * Texto de un párrafo: plano, con negrita (null si no hay) e imágenes.
   *
   * @param plain texto sin marcas
   * @param rich texto con negrita, o null
   * @param pics imágenes del párrafo
   */
  private record Parts(String plain, String rich, List<Pic> pics) {
  }

  /**
   * Imagen revisada, lista para guardar.
   *
   * @param info revisión de la imagen
   * @param bytes contenido
   * @param alt texto alternativo
   * @param zones zonas resaltadas
   */
  private record Resolved(Inspection info, byte[] bytes, String alt,
      List<HelpHighlightZone> zones) {
  }

  /**
   * Paso con imagen o negrita, antes de saber qué número de paso es.
   *
   * @param plain texto plano del paso
   * @param rich texto con negrita, o null
   * @param image imagen del paso, o null
   * @param line línea de la imagen (null si no se conoce)
   */
  private record Candidate(String plain, String rich, Resolved image,
      Integer line) {
  }

  /** Texto plano y con negrita de un tramo de línea. */
  private static final class Inline {

    /** Tramos de texto sin marcas. */
    private final List<String> plainParts = new ArrayList<>();

    /** Tramos de texto con {@code **negrita**}. */
    private final List<String> richParts = new ArrayList<>();

    /** Hubo negrita. */
    private boolean bold;

    /** El último carácter fue un asterisco literal. */
    private boolean lastStar;

    void visit(Node node, boolean inStrong) {
      if (node instanceof Text text) {
        literal(text.getLiteral());
      } else if (node instanceof Code code) {
        literal(code.getLiteral());
      } else if (node instanceof SoftLineBreak
          || node instanceof HardLineBreak) {
        literal(" ");
      } else if (node instanceof StrongEmphasis strong && !inStrong) {
        strong(strong);
      } else if (!(node instanceof Image || node instanceof HtmlInline)) {
        children(node, inStrong);
      }
    }

    void children(Node parent, boolean inStrong) {
      for (Node child = parent.getFirstChild(); child != null;
          child = child.getNext()) {
        visit(child, inStrong);
      }
    }

    String plain() {
      return collapse(String.join("", plainParts));
    }

    String rich() {
      return bold ? collapse(String.join("", richParts)) : null;
    }

    private void strong(StrongEmphasis strong) {
      Inline inner = new Inline();
      inner.children(strong, true);
      String text = String.join("", inner.plainParts);
      plainParts.add(text);
      if (text.isBlank()) {
        richParts.add(text);
        return;
      }
      String stripped = text.strip();
      int start = text.indexOf(stripped);
      richParts.add(text.substring(0, start) + "**" + stripped + "**"
          + text.substring(start + stripped.length()));
      bold = true;
      lastStar = false;
    }

    // Asteriscos literales seguidos se reducen a uno.
    private void literal(String text) {
      StringBuilder kept = new StringBuilder();
      for (int i = 0; i < text.length(); i++) {
        char c = text.charAt(i);
        if (c != '*' || !lastStar) {
          kept.append(c);
        }
        lastStar = c == '*';
      }
      plainParts.add(kept.toString());
      richParts.add(kept.toString());
    }
  }

  /** Funcionalidad en lectura. */
  private static final class Draft {

    /** Número de grupo. */
    private final int group;

    /** Número N.M. */
    private final String number;

    /** Título. */
    private final String title;

    /** Línea del encabezado. */
    private final Integer line;

    /** Líneas por apartado. */
    private final Map<HelpBlockType, List<String>> lines =
        new EnumMap<>(HelpBlockType.class);

    /** Pasos con imagen o negrita por apartado, en orden del documento. */
    private final Map<HelpBlockType, List<Candidate>> pending =
        new EnumMap<>(HelpBlockType.class);

    /** Pasos numerados ya emitidos por apartado. */
    private final Map<HelpBlockType, Integer> steps =
        new EnumMap<>(HelpBlockType.class);

    /** Avisos de la lectura. */
    private final List<HelpPublishReport.Entry> warnings = new ArrayList<>();

    /** Ruta de pantalla declarada (vacía si no hay o no es válida). */
    private Optional<String> route = Optional.empty();

    /** Ya apareció algún encabezado de apartado. */
    private boolean sawBlock;

    Draft(int groupParam, String numberParam, String titleParam,
        Integer lineParam) {
      this.group = groupParam;
      this.number = numberParam;
      this.title = titleParam;
      this.line = lineParam;
    }

    void add(HelpBlockType type, String text) {
      lines.computeIfAbsent(type, key -> new ArrayList<>()).add(text);
    }

    int nextStep(HelpBlockType type) {
      return steps.merge(type, 1, Integer::sum);
    }

    List<Candidate> candidatesOf(HelpBlockType type) {
      return pending.computeIfAbsent(type, key -> new ArrayList<>());
    }

    void warn(String code, String message, Integer at) {
      warnings.add(new HelpPublishReport.Entry(WARNING, code, number, title,
          message, at));
    }

    Map<HelpBlockType, String> blocks() {
      Map<HelpBlockType, String> blocks = new EnumMap<>(HelpBlockType.class);
      lines.forEach((type, typeLines) -> {
        String text = String.join("\n", typeLines);
        if (!text.isBlank()) {
          blocks.put(type, text);
        }
      });
      return blocks;
    }
  }

  /** Imágenes del paquete: revisión, zonas y contenido a guardar. */
  private static final class Pictures {

    /** Archivos del paquete por nombre. */
    private final Map<String, byte[]> files;

    /** Revisión de cada imagen, por nombre. */
    private final Map<String, Inspection> inspected = new HashMap<>();

    /** Imágenes guardadas, por hash. */
    private final Map<String, HelpImageContent> stored =
        new LinkedHashMap<>();

    Pictures(Map<String, byte[]> filesParam) {
      this.files = filesParam;
    }

    List<HelpImageContent> contents() {
      return List.copyOf(stored.values());
    }

    // Revisa la imagen; si no sirve avisa en la funcionalidad y da null.
    Resolved resolve(Draft draft, Pic pic) {
      String destination = pic.image().getDestination();
      Inline inline = new Inline();
      inline.children(pic.image(), false);
      String alt = inline.plain();
      byte[] bytes = files.get(destination);
      Inspection info = bytes == null ? null
          : inspected.computeIfAbsent(destination,
              key -> HelpImageInspector.inspect(bytes));
      String problem = problem(alt, bytes, info);
      if (problem != null) {
        draft.warn(problem, describe(problem, destination, info),
            pic.line());
        return null;
      }
      Optional<List<HelpHighlightZone>> zones =
          HelpZones.parse(pic.image().getTitle());
      if (zones.isEmpty()) {
        draft.warn("IMAGE_ZONE_INVALID", "Las zonas de «" + destination
            + "» no cumplen el formato «zona: x y w h»: "
            + "la imagen queda sin zonas", pic.line());
      }
      return new Resolved(info, bytes,
          alt.length() > MAX_ALT ? alt.substring(0, MAX_ALT) : alt,
          zones.orElse(List.of()));
    }

    HelpStepImage store(Resolved image) {
      HelpImageContent content = stored.computeIfAbsent(
          image.info().sha256(), key -> new HelpImageContent(
              UUID.randomUUID(), image.info().contentType(),
              image.info().sha256(), image.bytes()));
      return new HelpStepImage(content.imageId(), image.alt(),
          image.zones(), image.info().width(), image.info().height());
    }

    private static String problem(String alt, byte[] bytes,
        Inspection info) {
      if (alt.isEmpty()) {
        return "IMAGE_WITHOUT_ALT";
      }
      if (bytes == null) {
        return "IMAGE_MISSING";
      }
      return info.valid() ? null : info.errorCode();
    }

    private static String describe(String code, String destination,
        Inspection info) {
      String reason = switch (code) {
        case "IMAGE_WITHOUT_ALT" -> "no tiene texto alternativo";
        case "IMAGE_MISSING" -> "no viene en el paquete";
        default -> "no sirve: " + info.errorMessage();
      };
      return "La imagen «" + destination + "» " + reason
          + ". El paso queda sin imagen";
    }
  }

  /** Lee el contenido de los apartados de una funcionalidad. */
  private static final class BlockReader {

    /** Funcionalidad que se llena. */
    private final Draft draft;

    /** Imágenes del paquete. */
    private final Pictures pictures;

    BlockReader(Draft draftParam, Pictures picturesParam) {
      this.draft = draftParam;
      this.pictures = picturesParam;
    }

    void read(HelpBlockType block, Node node) {
      if (node instanceof Paragraph paragraph) {
        paragraph(block, paragraph);
      } else if (node instanceof BulletList || node instanceof OrderedList) {
        list(block, node);
      }
    }

    // Un párrafo es una línea del apartado; en «Ubicación», un paso.
    private void paragraph(HelpBlockType block, Paragraph paragraph) {
      Parts parts = parts(paragraph);
      if (parts.plain().isEmpty()) {
        outside(parts.pics());
        return;
      }
      draft.add(block, parts.plain());
      if (block == HelpBlockType.UBICACION) {
        candidate(block, parts, parts.pics());
      } else {
        outside(parts.pics());
      }
    }

    private void list(HelpBlockType block, Node list) {
      for (Node item = list.getFirstChild(); item != null;
          item = item.getNext()) {
        if (!(item instanceof ListItem listItem)) {
          continue;
        }
        if (block != HelpBlockType.PROCEDIMIENTO) {
          bullet(block, listItem);
        } else if (list instanceof OrderedList) {
          step(block, listItem);
        } else {
          subItems(listItem);
        }
      }
    }

    // Viñeta de un apartado con etiquetas: una línea por párrafo.
    private void bullet(HelpBlockType block, ListItem item) {
      for (Node child = item.getFirstChild(); child != null;
          child = child.getNext()) {
        read(block, child);
      }
    }

    // Paso numerado: «N. texto», sus viñetas como sub-ítems y su imagen.
    private void step(HelpBlockType block, ListItem item) {
      Paragraph first = firstParagraph(item);
      Parts main = first == null ? null : parts(first);
      if (main == null || main.plain().isEmpty()) {
        outside(main == null ? List.of() : main.pics());
        return;
      }
      draft.add(block, draft.nextStep(block) + ". " + main.plain());
      List<Pic> pics = new ArrayList<>(main.pics());
      for (Node child = first.getNext(); child != null;
          child = child.getNext()) {
        stepExtra(block, child, pics);
      }
      candidate(block, main, pics);
    }

    // Lo que sigue al texto de un paso: más imágenes o sub-ítems.
    private void stepExtra(HelpBlockType block, Node child, List<Pic> pics) {
      if (child instanceof Paragraph paragraph) {
        Parts extra = parts(paragraph);
        pics.addAll(extra.pics());
        if (!extra.plain().isEmpty()) {
          draft.add(block, SUB_ITEM + extra.plain());
        }
      } else if (child instanceof BulletList
          || child instanceof OrderedList) {
        subItems(child);
      }
    }

    private void subItems(Node node) {
      if (node instanceof Paragraph paragraph) {
        Parts parts = parts(paragraph);
        if (!parts.plain().isEmpty()) {
          draft.add(HelpBlockType.PROCEDIMIENTO, SUB_ITEM + parts.plain());
        }
        outside(parts.pics());
        return;
      }
      for (Node child = node.getFirstChild(); child != null;
          child = child.getNext()) {
        subItems(child);
      }
    }

    private Parts parts(Paragraph paragraph) {
      Inline inline = new Inline();
      List<Pic> pics = new ArrayList<>();
      Integer base = lineOf(paragraph);
      int breaks = 0;
      for (Node child = paragraph.getFirstChild(); child != null;
          child = child.getNext()) {
        if (child instanceof Image image) {
          pics.add(new Pic(image, base == null ? null : base + breaks));
        } else {
          breaks += child instanceof SoftLineBreak
              || child instanceof HardLineBreak ? 1 : 0;
          inline.visit(child, false);
        }
      }
      return new Parts(inline.plain(), inline.rich(), pics);
    }

    private void outside(List<Pic> pics) {
      pics.forEach(pic -> draft.warn("IMAGE_OUTSIDE_STEP", OUTSIDE_MESSAGE,
          pic.line()));
    }

    // Una imagen por paso: la primera se usa y las otras avisan.
    private void candidate(HelpBlockType block, Parts main, List<Pic> pics) {
      Resolved image = pics.isEmpty() ? null
          : pictures.resolve(draft, pics.get(0));
      pics.stream().skip(1).forEach(pic -> draft.warn("IMAGE_EXTRA",
          "El paso tiene más de una imagen: se usa la primera", pic.line()));
      if (image != null || main.rich() != null) {
        draft.candidatesOf(block).add(new Candidate(main.plain(), main.rich(),
            image, pics.isEmpty() ? null : pics.get(0).line()));
      }
    }

    private static Paragraph firstParagraph(ListItem item) {
      for (Node child = item.getFirstChild(); child != null;
          child = child.getNext()) {
        if (child instanceof Paragraph paragraph) {
          return paragraph;
        }
      }
      return null;
    }
  }

  /** Recorrido de un documento. */
  private static final class Run {

    /** Archivos del paquete por nombre. */
    private final Map<String, byte[]> files;

    /** Imágenes que el Markdown referencia, estén o no en el paquete. */
    private final Set<String> referenced;

    /** Imágenes del paquete. */
    private final Pictures pictures;

    /** Título de cada área. */
    private final Map<Integer, String> groupTitles = new HashMap<>();

    /** Funcionalidades publicadas. */
    private final List<HelpParsedFeature> features = new ArrayList<>();

    /** Detalles de paso. */
    private final List<HelpStepDetail> details = new ArrayList<>();

    /** Entradas del reporte. */
    private final List<HelpPublishReport.Entry> entries = new ArrayList<>();

    /** Números ya publicados. */
    private final Set<String> numbers = new HashSet<>();

    /** Títulos ya publicados. */
    private final Set<String> titles = new HashSet<>();

    /** Funcionalidad abierta (vacía si no hay o se omitió). */
    private Optional<Draft> draft = Optional.empty();

    /** Apartado abierto (vacío si no hay o no se reconoce). */
    private Optional<HelpBlockType> block = Optional.empty();

    Run(Map<String, byte[]> filesParam, Set<String> referencedParam) {
      this.files = filesParam;
      this.referenced = referencedParam;
      this.pictures = new Pictures(filesParam);
    }

    int published() {
      return features.size();
    }

    int skipped() {
      return (int) entries.stream()
          .filter(entry -> SKIPPED.equals(entry.severity())).count();
    }

    void walk(Document document) {
      for (Node node = document.getFirstChild(); node != null;
          node = node.getNext()) {
        dispatch(node);
      }
      closeFeature();
      files.keySet().stream().sorted()
          .filter(name -> !referenced.contains(name))
          .forEach(name -> entries.add(new HelpPublishReport.Entry(WARNING,
              "IMAGE_UNUSED", null, null, "La imagen «" + name
                  + "» no se usa en el manual y no se guardó", null)));
    }

    // Los totales cuentan todo; el detalle se corta en el tope del contrato.
    Result result() {
      int warnings = (int) entries.stream()
          .filter(entry -> WARNING.equals(entry.severity())).count();
      HelpPublishReport report = new HelpPublishReport(features.size(),
          skipped(), pictures.contents().size(), warnings,
          entries.stream().limit(MAX_REPORT_ENTRIES).toList());
      return new Result(new HelpParsedManual(List.copyOf(features),
          List.copyOf(details), report), pictures.contents());
    }

    private void dispatch(Node node) {
      if (node instanceof Heading heading) {
        heading(heading);
      } else {
        draft.ifPresent(open -> content(open, node));
      }
    }

    private void heading(Heading heading) {
      Inline inline = new Inline();
      inline.children(heading, false);
      String text = inline.plain();
      int level = heading.getLevel();
      if (level == AREA_LEVEL) {
        area(text);
      } else if (level == FEATURE_LEVEL) {
        openFeature(text, lineOf(heading));
      } else if (level == BLOCK_LEVEL) {
        draft.ifPresent(open -> openBlock(open, text));
      }
    }

    private void area(String text) {
      closeFeature();
      Matcher matcher = AREA.matcher(text);
      if (matcher.matches()) {
        groupTitles.put(Integer.parseInt(matcher.group(1)),
            matcher.group(2).strip());
      }
    }

    private void openFeature(String text, Integer line) {
      closeFeature();
      Matcher matcher = HelpManualWalker.FEATURE.matcher(text);
      if (!matcher.matches()) {
        entries.add(new HelpPublishReport.Entry(SKIPPED,
            FEATURE_NUMBER_INVALID, null, text,
            "El título no empieza con un número N.M (ej. «4.2 Título»)",
            line));
        return;
      }
      int group = Integer.parseInt(matcher.group(1));
      draft = Optional.of(new Draft(group, group + "." + matcher.group(2),
          matcher.group(TITLE_GROUP).strip(), line));
    }

    private void openBlock(Draft open, String text) {
      open.sawBlock = true;
      Matcher number = BLOCK_NUMBER.matcher(text);
      block = HelpBlockType.fromHeading(
          number.matches() ? number.group(1) : text);
    }

    private void content(Draft open, Node node) {
      if (!open.sawBlock) {
        if (node instanceof Paragraph paragraph) {
          Inline inline = new Inline();
          inline.children(paragraph, false);
          route(open, inline.plain());
        }
      } else {
        block.ifPresent(type ->
            new BlockReader(open, pictures).read(type, node));
      }
    }

    private void route(Draft open, String text) {
      Matcher matcher = ROUTE.matcher(text);
      if (!matcher.matches()) {
        return;
      }
      String value = matcher.group(1).strip();
      try {
        open.route = Optional.of(new HelpAppRoute(value).value());
      } catch (HelpInvalidRouteException e) {
        open.warn("ROUTE_INVALID", "La ruta de pantalla «" + value
            + "» no es válida: la guía queda sin ruta", open.line);
      }
    }

    private void closeFeature() {
      draft.ifPresent(this::close);
      draft = Optional.empty();
      block = Optional.empty();
    }

    private void close(Draft closing) {
      Map<HelpBlockType, String> blocks = closing.blocks();
      if (blocks.isEmpty()) {
        skip(closing, FEATURE_WITHOUT_BLOCKS, "No tiene ningún apartado "
            + "«###» reconocible con contenido (Lógica, Ubicación, "
            + "Procedimiento, Resultado, Errores)");
      } else if (numbers.contains(closing.number)) {
        skip(closing, FEATURE_NUMBER_DUPLICATED, "El número "
            + closing.number + " ya apareció: se publica la primera");
      } else if (titles.contains(HelpTitleKey.of(closing.title))) {
        skip(closing, FEATURE_TITLE_DUPLICATED,
            "El título ya apareció: se publica la primera");
      } else {
        publish(closing, blocks);
      }
    }

    private void skip(Draft skipped, String code, String message) {
      entries.add(new HelpPublishReport.Entry(SKIPPED, code, skipped.number,
          skipped.title, message, skipped.line));
    }

    private void publish(Draft published, Map<HelpBlockType, String> blocks) {
      numbers.add(published.number);
      titles.add(HelpTitleKey.of(published.title));
      entries.addAll(published.warnings);
      for (HelpBlockType type : List.of(HelpBlockType.UBICACION,
          HelpBlockType.PROCEDIMIENTO)) {
        if (blocks.containsKey(type)) {
          attach(published, type, blocks.get(type));
        }
      }
      features.add(new HelpParsedFeature(published.group,
          groupTitles.getOrDefault(published.group, "Área " + published.group),
          published.number, published.title, 0, blocks,
          published.route.orElse(null)));
    }

    // Une cada paso con imagen o negrita con su ordinal (HelpStepOrder).
    private void attach(Draft source, HelpBlockType type, String text) {
      List<Candidate> candidates = source.pending.getOrDefault(type,
          List.of());
      if (candidates.isEmpty()) {
        return;
      }
      List<HelpItem> steps = HelpStepOrder.steps(type,
          HelpBlockItems.parse(type, text));
      int from = 0;
      for (Candidate candidate : candidates) {
        int index = indexOf(steps, candidate.plain(), from);
        if (index >= 0) {
          from = index + 1;
          details.add(new HelpStepDetail(source.number, type, index,
              candidate.rich(), candidate.image() == null ? null
                  : pictures.store(candidate.image())));
        } else if (candidate.image() != null) {
          entries.add(new HelpPublishReport.Entry(WARNING,
              "IMAGE_OUTSIDE_STEP", source.number, source.title,
              OUTSIDE_MESSAGE, candidate.line()));
        }
      }
    }

    private static int indexOf(List<HelpItem> steps, String plain, int from) {
      for (int i = from; i < steps.size(); i++) {
        if (steps.get(i).text().equals(plain)) {
          return i;
        }
      }
      return -1;
    }
  }
}
