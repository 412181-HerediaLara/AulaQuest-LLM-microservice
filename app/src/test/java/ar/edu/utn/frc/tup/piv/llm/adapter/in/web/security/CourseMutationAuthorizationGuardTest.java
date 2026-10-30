package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Guarda estructural F19: todo método de controller que muta un recurso de curso (anotado con
 * {@code @PostMapping}, {@code @PutMapping}, {@code @PatchMapping} o {@code @DeleteMapping}) y
 * autoriza al docente del curso debe exigir además permiso de escritura, es decir, llamar a
 * {@code requireCourseMutation(}, directamente o a través de un método de autorización de recursos
 * que lo envuelva.
 *
 * <p>El análisis es textual: se quitan comentarios y literales, se resuelve el cuerpo del método
 * hasta su llave de cierre y se incluyen los métodos privados de la misma clase que ese cuerpo
 * invoca (p. ej. {@code authorizeMutation}, {@code authForMutation}), porque es ahí donde suele
 * vivir la llamada de autorización.
 *
 * <p>Dos listas explícitas controlan el resultado:
 *
 * <ul>
 *   <li>{@link #EXCEPCIONES}: mutadores que autorizan al curso sin cambiar estado. Cada entrada
 *       documenta su motivo. Máximo {@value #MAX_EXCEPCIONES}.
 *   <li>{@link #PENDIENTES_DE_MIGRAR}: deuda temporal conocida. El test exige que cada entrada
 *       <em>siga</em> violando, así que cuando se migra un método la entrada debe quitarse.
 * </ul>
 */
class CourseMutationAuthorizationGuardTest {

  /** Tope de excepciones documentadas: más que esto es señal de que el guarda perdió sentido. */
  private static final int MAX_EXCEPCIONES = 12;

  /** Raíz de los controllers de producción, resuelta desde el módulo app o desde el repo. */
  private static final Path MAIN_JAVA = resolveMainJava();

  /** Anotaciones HTTP que mutan estado. */
  private static final Pattern MUTATION_MAPPING =
      Pattern.compile("@(Post|Put|Patch|Delete|Request)Mapping\\b");

  /** Autorización de docente sobre el curso (incluye la identidad, que también cuenta). */
  private static final Pattern COURSE_AUTHORIZATION =
      Pattern.compile("\\b(requireTeacher|requireCourseTeacher|requirePermittedUser|requirePermittedUserOrService|requirePermittedUserOrService|requirePermittedUser|requireCourseWrite|requireCourseResourceMutation)\\s*\\(");

  /** Autorización de escritura sobre el curso. */
  private static final Pattern WRITE_AUTHORIZATION =
      Pattern.compile("\\brequireCourseMutation\\s*\\(");

  /** Llamadas sin calificar: candidatas a métodos privados de la misma clase. */
  private static final Pattern UNQUALIFIED_CALL =
      Pattern.compile("(?<![.\\w])(\\w+)\\s*\\(");

  /** Declaración de método privado: {@code private <tipo> nombre(...) {}}. */
  private static final Pattern PRIVATE_METHOD =
      Pattern.compile("\\bprivate\\b[^;{}()=]*?\\b(\\w+)\\s*\\([^)]*\\)\\s*(?:throws[^{;]*)?\\{");

  /** Argumentos de la propia anotación de mapeo, p. ej. {@code ("/{id}")}. */
  private static final Pattern MAPPING_ARGS = Pattern.compile("\\s*(\\([^)]*\\))?");

  /** Anotaciones dentro de una firma, para hallar el nombre real del método. */
  private static final Pattern ANNOTATION = Pattern.compile("@\\w+(\\s*\\([^)]*\\))?");

  /**
   * Mutadores que autorizan al curso sin modificar estado. Formato obligatorio: {@code
   * Clase#método - motivo}.
   */
  private static final List<String> EXCEPCIONES = List.of(
      "EligibleInteractionsController#preview - vista previa de anonimización sobre una muestra"
          + " fija: EligibleInteractionsService.anonymizePreview no persiste ni cambia estado.",
      "CourseGoldenSetController#getDetailsBatch - consulta por lote de versiones y casos que"
          + " solo lee datos publicados, sin modificar estado ni persistencia.",
      "EvaluatorSkillsController#addFavorite - acción personal del usuario: fija una skill a favoritos"
          + " en su perfil sin mutar recursos del curso.",
      "EvaluatorSkillsController#cloneSkill - acción personal del usuario: clona una skill pública"
          + " como skill privada propia sin mutar recursos de ningún curso.",
      "EvaluatorSkillsController#removeFavorite - acción personal del usuario: remueve una skill"
          + " de favoritos en su perfil sin mutar recursos del curso.",
      "RagController#decodeImage - lectura y decodificación de imagen: procesa bytes de imagen y"
          + " genera descripción textual sin modificar estado ni persistencia.",
      "VersionedSkillsController#clone - acción personal del usuario: genera clon privado propio sin"
          + " asociar ni mutar recursos de curso.",
      "VersionedSkillsController#estimate - cálculo puro de presupuesto de contexto sobre el texto"
          + " recibido; solo resuelve la identidad del llamador y no escribe nada.",
      "VersionedSkillsController#favorite - acción personal del usuario: marca una versión de skill como"
          + " favorita del llamador sin mutar recursos de curso.",
      "VersionedSkillsController#migrateFavorite - acción personal del usuario: migra favoritos del"
          + " propio llamador entre versiones sin mutar recursos de curso.",
      "VersionedSkillsController#promoteTag - acción global de administrador: promueve tag a nivel"
          + " global del catálogo sin alcance ni mutación de curso.",
      "VersionedSkillsController#unfavorite - acción personal del usuario: remueve versión de favoritos"
          + " del llamador sin mutar recursos de curso.");

  /**
   * Deuda F19-G4 (RAG, skills versionadas, presets y skills del evaluador): mutadores que autorizan al curso sin exigir escritura y que aún no se migran. Cada entrada debe seguir violando; el test lo verifica. Quitar cada entrada al migrarla.
   */
  // Chat usa ahora requireRagParticipant, una autorización explícita de consulta
  // propia/docente, probada por HTTP. No se agrega una excepción de escritura.
  private static final Set<String> PENDIENTES_DE_MIGRAR = Set.of();

  @Test
  void everyCourseMutationAlsoRequiresWriteAccess() {
    var violations = violations();
    var excepciones = excepcionKeys();

    var sinDeuda = new TreeSet<>(violations);
    sinDeuda.removeAll(excepciones);
    sinDeuda.removeAll(PENDIENTES_DE_MIGRAR);

    assertThat(sinDeuda)
        .as(
            "Mutadores de curso que autorizan al docente pero no llaman a requireCourseMutation;"
                + " agregar la llamada o, si es una lectura/preview sin efecto, documentarlo en"
                + " EXCEPCIONES")
        .isEmpty();
  }

  @Test
  void pendientesStillViolateSoTheListShrinksWhenMigrated() {
    var violations = violations();

    assertThat(violations)
        .as("Pendientes de migrar que ya no violan: quitarlas de PENDIENTES_DE_MIGRAR")
        .containsAll(PENDIENTES_DE_MIGRAR);
    assertThat(mutators().keySet())
        .as("Toda pendiente debe corresponder a un mutador existente")
        .containsAll(PENDIENTES_DE_MIGRAR);
  }

  @Test
  void exceptionsAreBoundedDocumentedAndStillExist() {
    assertThat(EXCEPCIONES).hasSizeLessThanOrEqualTo(MAX_EXCEPCIONES);
    for (String entrada : EXCEPCIONES) {
      assertThat(entrada).as("formato 'Clase#método - motivo'").matches("[A-Za-z]+#\\w+ - .{20,}");
      String clave = entrada.substring(0, entrada.indexOf(" - "));
      assertThat(mutators().keySet())
          .as("la excepción %s debe corresponder a un mutador existente", clave)
          .contains(clave);
    }
  }

  @Test
  void scannerSeesTheMutatorsAndTheirAuthorization() {
    var mutators = mutators();

    assertThat(mutators).hasSizeGreaterThan(50);
    assertThat(mutators.get("CourseGoldenSetController#publish"))
        .satisfies(
            body -> {
              assertThat(COURSE_AUTHORIZATION.matcher(body).find()).isTrue();
              assertThat(WRITE_AUTHORIZATION.matcher(body).find()).isTrue();
            });
  }

  @Test
  void participantAuthorizationIsConfinedToTheChatQueryAndStillChecksDelegation() {
    var methods = mutators();
    assertThat(methods.entrySet().stream()
        .filter(entry -> entry.getValue().contains("requireRagParticipant("))
        .map(Map.Entry::getKey).toList()).containsExactly("RagController#chat");
    assertThat(methods.get("RagController#chat")).contains("requireLearner(", "responder(");
  }

  /** Claves {@code Clase#método} de los mutadores que autorizan al curso sin escritura. */
  private static List<String> violations() {
    var result = new ArrayList<String>();
    for (var entry : mutators().entrySet()) {
      String body = entry.getValue();
      if (COURSE_AUTHORIZATION.matcher(body).find() && !WRITE_AUTHORIZATION.matcher(body).find()) {
        result.add(entry.getKey());
      }
    }
    return result;
  }

  private static Set<String> excepcionKeys() {
    var keys = new HashSet<String>();
    for (String entrada : EXCEPCIONES) {
      keys.add(entrada.substring(0, entrada.indexOf(" - ")));
    }
    return keys;
  }

  /**
   * Mapa {@code Clase#método} → texto del cuerpo del método más el de los métodos privados que
   * invoca, todo dentro de la misma clase.
   */
  private static Map<String, String> mutators() {
    var mutators = new TreeMap<String, String>();
    for (Path file : controllerFiles()) {
      String source = strip(read(file));
      String cls = file.getFileName().toString().replace(".java", "");
      Map<String, String> privateBodies = privateMethodBodies(source);
      Matcher annotation = MUTATION_MAPPING.matcher(source);
      while (annotation.find()) {
        int open = source.indexOf('{', annotation.end());
        if (open < 0) {
          continue;
        }
        if (annotation.group(1).equals("Request")
            && !source.substring(annotation.end(), open).matches("(?s).*method\\s*=\\s*\\{?[^}]*\\b(POST|PUT|PATCH|DELETE)\\b.*")) {
          continue;
        }
        Matcher mappingArgs = MAPPING_ARGS.matcher(source).region(annotation.end(), open);
        mappingArgs.lookingAt();
        String name = methodName(source.substring(mappingArgs.end(), open));
        String body = source.substring(open, matchingClose(source, open));
        mutators.put(cls + "#" + name, body + " " + helperBodies(body, privateBodies, name));
      }
    }
    return mutators;
  }

  /** Concatena los cuerpos de los métodos privados alcanzables desde {@code body}. */
  private static String helperBodies(String body, Map<String, String> privateBodies, String self) {
    var included = new StringBuilder();
    Set<String> seen = new HashSet<>();
    Deque<String> pending = new ArrayDeque<>();
    pending.push(body);
    while (!pending.isEmpty()) {
      Matcher call = UNQUALIFIED_CALL.matcher(pending.pop());
      while (call.find()) {
        String candidate = call.group(1);
        if (!candidate.equals(self) && privateBodies.containsKey(candidate) && seen.add(candidate)) {
          String helper = privateBodies.get(candidate);
          included.append(' ').append(helper);
          pending.push(helper);
        }
      }
    }
    return included.toString();
  }

  private static Map<String, String> privateMethodBodies(String source) {
    var bodies = new TreeMap<String, String>();
    Matcher declaration = PRIVATE_METHOD.matcher(source);
    while (declaration.find()) {
      int open = declaration.end() - 1;
      bodies.putIfAbsent(declaration.group(1), source.substring(open, matchingClose(source, open)));
    }
    return bodies;
  }

  /** Nombre del método a partir del texto entre la anotación de mapeo y la llave de apertura. */
  private static String methodName(String signature) {
    String withoutAnnotations = ANNOTATION.matcher(signature).replaceAll(" ");
    int paren = withoutAnnotations.indexOf('(');
    String head = withoutAnnotations.substring(0, paren).trim();
    return head.substring(head.lastIndexOf(' ') + 1);
  }

  /** Índice de la llave que cierra la que abre en {@code open}. */
  private static int matchingClose(String source, int open) {
    int depth = 0;
    for (int i = open; i < source.length(); i++) {
      char c = source.charAt(i);
      if (c == '{') {
        depth++;
      } else if (c == '}') {
        depth--;
        if (depth == 0) {
          return i;
        }
      }
    }
    return source.length() - 1;
  }

  /** Quita comentarios y literales de texto para que sus llaves o paréntesis no engañen. */
  private static String strip(String source) {
    var out = new StringBuilder(source.length());
    int i = 0;
    while (i < source.length()) {
      char c = source.charAt(i);
      if (source.startsWith("//", i)) {
        int eol = source.indexOf('\n', i);
        i = eol < 0 ? source.length() : eol;
      } else if (source.startsWith("/*", i)) {
        int end = source.indexOf("*/", i + 2);
        i = end < 0 ? source.length() : end + 2;
        out.append(' ');
      } else if (c == '"' || c == '\'') {
        int j = i + 1;
        while (j < source.length() && source.charAt(j) != c) {
          j += source.charAt(j) == '\\' ? 2 : 1;
        }
        out.append(c).append(c);
        i = j + 1;
      } else {
        out.append(c);
        i++;
      }
    }
    return out.toString();
  }

  private static List<Path> controllerFiles() {
    try (Stream<Path> files = Files.walk(MAIN_JAVA)) {
      return files
          .filter(p -> p.getFileName().toString().endsWith("Controller.java"))
          .sorted()
          .toList();
    } catch (IOException e) {
      throw new IllegalStateException("no se pudo recorrer " + MAIN_JAVA, e);
    }
  }

  private static String read(Path file) {
    try {
      return Files.readString(file, StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new IllegalStateException("no se pudo leer " + file, e);
    }
  }

  private static Path resolveMainJava() {
    Path fromModule = Path.of("src/main/java/ar/edu/utn/frc/tup/piv/llm");
    Path fromRepo = Path.of("app/src/main/java/ar/edu/utn/frc/tup/piv/llm");
    Path root = Files.isDirectory(fromModule) ? fromModule : fromRepo;
    return root.toAbsolutePath().normalize();
  }
}
