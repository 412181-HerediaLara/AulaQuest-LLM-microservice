package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.application.service.CourseRubricPackService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseRubricPackService.PackVersion;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.DimensionCustomInput;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.springframework.stereotype.Service;

/** Arma el paquete que el docente descarga para calibrar con su propio
 * agente de IA: la guía (skill y versión pegable), el glosario, el esquema v2, los
 * ejemplos, la guía de errores, el prompt de casos y un
 * {@code contexto.json} con lo que este servicio ya sabe del curso o
 * desafío. Todo se arma en memoria; no llama a otros servicios. */
@Service
public class CalibrationPackageService {
  /** Nombre del archivo de contexto dentro del paquete. */
  static final String CONTEXT_FILE = "contexto.json";
  /** Nombre de la versión para pegar en un chat. */
  static final String PEGABLE_FILE = "instrucciones-pegables.md";
  /** Prompt autocontenido para generar casos por objetivo. */
  static final String GOLDEN_PROMPT_FILE = "golden-cases-prompt.md";
  /** Glosario del docente, generado desde el recurso único. */
  static final String GLOSSARY_FILE = "glosario.md";
  /** Esquema v2 dentro del paquete. */
  static final String SCHEMA_FILE = "reference/rubric-bundle-v2.schema.json";
  /** Guía de errores frecuentes dentro del paquete. */
  static final String ERRORS_FILE = "reference/errores-frecuentes.md";
  /** Ejemplo de bundle de curso dentro del paquete. */
  static final String COURSE_EXAMPLE_FILE = "reference/ejemplo-curso.json";
  /** Ejemplo de bundle de desafío dentro del paquete. */
  static final String CHALLENGE_EXAMPLE_FILE = "reference/ejemplo-desafio.json";
  /** Nota cuando el nombre del curso no llegó con el pedido (paquete sin contexto). */
  static final String NOTE_COURSE_DATA = "Pedile al docente solo el nombre del curso.";
  /** Nota que se muestra cuando el enunciado no lo guarda este servicio. */
  static final String NOTE_STATEMENT =
      "Este servicio no guarda el enunciado del desafío: pegalo acá antes de usar el paquete.";
  /** Nota cuando el curso no tiene rúbrica publicada. */
  static final String NOTE_NO_RUBRIC =
      "Este curso todavía no tiene una rúbrica publicada: definí las dimensiones y los pesos con el paso 3.";
  /** Nota cuando la rúbrica es la del curso y el desafío puede tener ajustes. */
  static final String NOTE_CHALLENGE_RUBRIC =
      "Es la rúbrica publicada del curso; si el desafío tiene ajustes propios, revisalos en el paso 3.";
  /** Estado de una versión de rúbrica publicada. */
  private static final String PUBLISHED_STATE = "PUBLISHED";
  /** Campo JSON del nombre. */
  private static final String NAME_FIELD = "nombre";
  /** Campo JSON de la nota. */
  private static final String NOTE_FIELD = "nota";
  /** Nombre del paquete de plataforma, sin curso. */
  private static final String PLATFORM_NAME = "calibracion-plataforma.zip";

  /** Pack de rúbricas del curso, solo lectura. */
  private final CourseRubricPackService packs;
  /** Serializador JSON del servicio. */
  private final ObjectMapper mapper;
  /** Glosario único del docente. */
  private final TeacherGlossary glossary;

  /** @param packsParam rúbricas del curso (lectura)
   * @param mapperParam serializador JSON
   * @param glossaryParam glosario único del docente */
  public CalibrationPackageService(CourseRubricPackService packsParam, ObjectMapper mapperParam,
      TeacherGlossary glossaryParam) {
    this.packs = packsParam;
    this.mapper = mapperParam;
    this.glossary = glossaryParam;
  }

  /** Paquete descargable: nombre del archivo y contenido ZIP.
   * @param fileName nombre sugerido para la descarga
   * @param zip contenido del archivo */
  public record CalibrationPackage(String fileName, byte[] zip) { }

  /** Arma el paquete. Con {@code challengeId} es de desafío; sin él, de
   * curso. Con {@code courseId} nulo es el paquete genérico de plataforma
   * (kind COURSE sin curso).
   * @param courseId curso, o nulo para el paquete de plataforma
   * @param challengeId desafío del curso, o nulo
   * @return el paquete listo para descargar */
  public CalibrationPackage build(UUID courseId, UUID challengeId) {
    return build(courseId, challengeId, Names.NONE);
  }

  /** Nombres que la plataforma ya conoce y este servicio no guarda.
   * @param courseName nombre del curso, o nulo
   * @param challengeTitle título del desafío, o nulo */
  public record Names(String courseName, String challengeTitle) {
    /** Sin nombres: el paquete pide el del curso. */
    public static final Names NONE = new Names(null, null);
  }

  /** @param courseId curso, o nulo para el paquete de plataforma
   * @param challengeId desafío del curso, o nulo
   * @param names nombres del curso y del desafío, como los conoce quien pide
   * @return el paquete listo para descargar */
  public CalibrationPackage build(UUID courseId, UUID challengeId, Names names) {
    Map<String, byte[]> entries = new LinkedHashMap<>();
    entries.put(CONTEXT_FILE, json(context(courseId, challengeId, names)));
    entries.put(TeacherPackageResources.SKILL_FILE, text(TeacherPackageResources.skill()));
    String glossaryMarkdown = glossary.markdown();
    entries.put(PEGABLE_FILE, text(TeacherPackageResources.pegable(glossaryMarkdown)));
    entries.put(GLOSSARY_FILE, text(glossaryMarkdown));
    entries.put(GOLDEN_PROMPT_FILE, TeacherPackageResources.bytes(GOLDEN_PROMPT_FILE));
    entries.put(SCHEMA_FILE, TeacherPackageResources.schemaBytes());
    entries.put(COURSE_EXAMPLE_FILE, TeacherPackageResources.bytes(COURSE_EXAMPLE_FILE));
    entries.put(CHALLENGE_EXAMPLE_FILE, TeacherPackageResources.bytes(CHALLENGE_EXAMPLE_FILE));
    entries.put(ERRORS_FILE, TeacherPackageResources.bytes(ERRORS_FILE));
    return new CalibrationPackage(fileName(courseId, challengeId), zip(entries));
  }

  /** @param courseId curso, o nulo
   * @param challengeId desafío, o nulo
   * @param names nombres del curso y del desafío
   * @return el {@code contexto.json} con lo que se conoce */
  ObjectNode context(UUID courseId, UUID challengeId, Names names) {
    ObjectNode root = mapper.createObjectNode();
    root.put("kind", challengeId == null ? "COURSE" : "CHALLENGE");
    putUuid(root, "course_id", courseId);
    putUuid(root, "challenge_id", challengeId);
    root.set("curso", course(names.courseName()));
    root.set("desafio", challenge(challengeId, names.challengeTitle()));
    root.set("rubrica_vigente", rubric(courseId, challengeId));
    return root;
  }

  private ObjectNode course(String courseName) {
    ObjectNode node = mapper.createObjectNode();
    node.put(NAME_FIELD, clean(courseName));
    if (clean(courseName).isEmpty()) {
      node.put(NOTE_FIELD, NOTE_COURSE_DATA);
    } else {
      node.putNull(NOTE_FIELD);
    }
    return node;
  }

  private ObjectNode challenge(UUID challengeId, String title) {
    ObjectNode node = mapper.createObjectNode();
    if (challengeId == null) {
      node.putNull("titulo");
      node.putNull("enunciado");
      node.putNull(NOTE_FIELD);
      return node;
    }
    node.put("titulo", clean(title));
    node.put("enunciado", "");
    node.put(NOTE_FIELD, NOTE_STATEMENT);
    return node;
  }

  private static String clean(String text) {
    return text == null ? "" : text.strip();
  }

  private ObjectNode rubric(UUID courseId, UUID challengeId) {
    ObjectNode node = mapper.createObjectNode();
    PackVersion pack = published(courseId);
    if (pack == null) {
      node.putNull("version_id");
      node.put(NAME_FIELD, "");
      node.set("dimensiones", mapper.createArrayNode());
      node.put(NOTE_FIELD, NOTE_NO_RUBRIC);
      return node;
    }
    node.put("version_id", pack.id().toString());
    node.put(NAME_FIELD, pack.name());
    ArrayNode dimensions = node.putArray("dimensiones");
    for (DimensionCustomInput dimension : pack.dimensions()) {
      ObjectNode item = dimensions.addObject();
      item.put("clave", dimension.key());
      item.put(NAME_FIELD, dimension.label());
      item.put("descripcion", dimension.criterion());
      if (dimension.weight() == null) {
        item.putNull("peso");
      } else {
        item.put("peso", dimension.weight());
      }
    }
    if (challengeId == null) {
      node.putNull(NOTE_FIELD);
    } else {
      node.put(NOTE_FIELD, NOTE_CHALLENGE_RUBRIC);
    }
    return node;
  }

  // La rúbrica publicada más nueva del curso, o nulo si no hay ninguna.
  private PackVersion published(UUID courseId) {
    if (courseId == null) {
      return null;
    }
    return packs.list(courseId).stream()
        .filter(pack -> PUBLISHED_STATE.equals(pack.state()))
        .max(Comparator.comparingInt(PackVersion::version))
        .orElse(null);
  }

  private static String fileName(UUID courseId, UUID challengeId) {
    if (courseId == null) {
      return PLATFORM_NAME;
    }
    if (challengeId == null) {
      return "calibracion-curso-" + courseId + ".zip";
    }
    return "calibracion-desafio-" + challengeId + ".zip";
  }

  private void putUuid(ObjectNode node, String field, UUID value) {
    if (value == null) {
      node.putNull(field);
    } else {
      node.put(field, value.toString());
    }
  }

  private byte[] json(ObjectNode node) {
    try {
      return mapper.writerWithDefaultPrettyPrinter().writeValueAsString(node).getBytes(StandardCharsets.UTF_8);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("No se pudo serializar contexto.json", e);
    }
  }

  private static byte[] text(String content) {
    return content.getBytes(StandardCharsets.UTF_8);
  }

  /** Empaqueta los archivos en un ZIP en memoria, en el orden del mapa.
   * @param entries nombre dentro del ZIP y contenido
   * @return bytes del ZIP */
  static byte[] zip(Map<String, byte[]> entries) {
    ByteArrayOutputStream buffer = new ByteArrayOutputStream();
    try (ZipOutputStream zip = new ZipOutputStream(buffer, StandardCharsets.UTF_8)) {
      for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
        writeEntry(zip, entry.getKey(), entry.getValue());
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return buffer.toByteArray();
  }

  private static void writeEntry(ZipOutputStream zip, String name, byte[] content) throws IOException {
    zip.putNextEntry(new ZipEntry(name));
    zip.write(content);
    zip.closeEntry();
  }
}
