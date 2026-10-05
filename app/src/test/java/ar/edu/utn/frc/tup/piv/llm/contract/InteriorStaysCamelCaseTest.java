package ar.edu.utn.frc.tup.piv.llm.contract;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Guards the interior of {@code llm-service}: the hexagonal layers below the HTTP adapter keep
 * working in camelCase and must never import an HTTP wire-naming annotation. Only the boundary DTOs
 * under {@code adapter/in/web/**} (and their counterparts) may declare {@code @JsonProperty}.
 *
 * <p>The migration only renames the wire. {@code domain/}, {@code application/},
 * {@code adapter/out/persistence/} and the {@code moderation/*} and {@code shadow/*} interiors stay
 * camelCase, so a Jackson naming annotation appearing there is a regression. A small set of
 * preexisting files is listed below; they already imported a Jackson annotation before the
 * migration and were deliberately left untouched.
 */
class InteriorStaysCamelCaseTest {

  /** Root of the service's production sources, relative to the repository root. */
  private static final String MAIN = "app/src/main/java/ar/edu/utn/frc/tup/piv/llm/";

  /**
   * Interior packages that must not import a wire-naming annotation. Recursive: each entry covers
   * its whole subtree.
   */
  private static final List<String> INTERIOR_PACKAGES = List.of(
      MAIN + "domain",
      MAIN + "application",
      MAIN + "adapter/out/persistence",
      MAIN + "moderation/domain",
      MAIN + "moderation/application",
      MAIN + "shadow/domain",
      MAIN + "shadow/application");

  /**
   * The wire-naming annotations the migration forbids inside the interior (import or fully
   * qualified usage). {@code JsonUnwrapped}, {@code JsonIgnore} and friends are out of scope: they
   * do not rename a wire property.
   */
  private static final List<String> FORBIDDEN_ANNOTATIONS = List.of(
      "com.fasterxml.jackson.annotation.JsonProperty",
      "com.fasterxml.jackson.annotation.JsonNaming",
      "com.fasterxml.jackson.annotation.JsonAlias");

  /**
   * Known, preexisting exceptions (verified against {@code git diff}: not touched by this
   * migration). They are annotated here on purpose, not as a blanket allowance: any other offline
   * file becomes a failure. Removing one of these lines when the file is finally cleaned is fine;
   * adding a line to hide a new interior annotation is not.
   */
  private static final Set<String> KNOWN_EXCEPTIONS = Set.of(
      MAIN + "domain/rag/DocumentChunk.java",
      MAIN + "adapter/out/persistence/JdbcGenerationRequestStore.java",
      MAIN + "moderation/domain/ModerationRetentionPolicy.java");

  private static final String JAVA_SUFFIX = ".java";

  @Test
  void interiorLayersDoNotImportWireNamingAnnotations() throws IOException {
    Path root = repoRoot();
    Set<String> offenders = new TreeSet<>();
    int scanned = 0;

    for (String packagePath : INTERIOR_PACKAGES) {
      Path directory = root.resolve(packagePath);
      if (!Files.isDirectory(directory)) {
        continue;
      }
      try (Stream<Path> files = Files.walk(directory)) {
        List<Path> javaFiles = files.filter(path -> path.toString().endsWith(JAVA_SUFFIX)).toList();
        for (Path file : javaFiles) {
          scanned++;
          String source = Files.readString(file, StandardCharsets.UTF_8);
          if (mentionsForbiddenAnnotation(source)) {
            offenders.add(relative(root, file));
          }
        }
      }
    }

    assertThat(scanned).as("interior Java files scanned").isGreaterThan(0);

    Set<String> unexpected = new TreeSet<>(offenders);
    unexpected.removeAll(KNOWN_EXCEPTIONS);

    assertThat(unexpected)
        .as("Interior layers must stay camelCase: only the preexisting exceptions may use %s",
            FORBIDDEN_ANNOTATIONS)
        .isEmpty();
  }

  private static boolean mentionsForbiddenAnnotation(String source) {
    return FORBIDDEN_ANNOTATIONS.stream().anyMatch(source::contains);
  }

  private static String relative(Path root, Path file) {
    return root.relativize(file).toString().replace('\\', '/');
  }

  /** Walks up from the working directory to the repository root (works from the root or {@code app/}). */
  private static Path repoRoot() {
    for (Path directory = Path.of("").toAbsolutePath(); directory != null; directory = directory.getParent()) {
      if (Files.isDirectory(directory.resolve(MAIN))) {
        return directory;
      }
    }
    throw new IllegalStateException("No se encontró la raíz del repo desde " + Path.of("").toAbsolutePath());
  }
}
