package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag.github;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositoryFile;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositoryLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositoryRef;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class RepositoryFileSelectorTest {

  private static final ObjectMapper JSON = new ObjectMapper();

  private static final String TREE = """
      {"tree":[
        {"type":"blob","path":"src/main/java/A.java","sha":"a","size":10},
        {"type":"blob","path":"src/test/java/B.java","sha":"b2","size":10},
        {"type":"blob","path":"docs/b.md","sha":"b","size":10},
        {"type":"blob","path":"docs/test/guia.md","sha":"b3","size":10},
        {"type":"blob","path":"README.md","sha":"c","size":10},
        {"type":"blob","path":"zzz.md","sha":"d","size":10},
        {"type":"blob","path":"node_modules/x.md","sha":"e","size":10},
        {"type":"blob","path":"big.pdf","sha":"f","size":99999999},
        {"type":"tree","path":"docs","sha":"g"}
      ]}
      """;

  @Test
  void selectsDocumentationFirstAndDeterministically() throws Exception {
    List<RepositoryFile> manifest = new ArrayList<>();
    List<RepositoryFileSelector.Candidate> selected =
        new RepositoryFileSelector(limits(), false).select(tree(), ref(), manifest);

    assertThat(selected).extracting(RepositoryFileSelector.Candidate::path)
        .containsExactly("README.md", "docs/b.md", "docs/test/guia.md", "zzz.md");
    assertThat(manifest).extracting(RepositoryFile::path)
        .contains("src/main/java/A.java", "src/test/java/B.java", "node_modules/x.md", "big.pdf");
    assertThat(manifest).filteredOn(file -> "big.pdf".equals(file.path()))
        .extracting(RepositoryFile::exclusionReason)
        .containsExactly("FILE_TOO_LARGE");
  }

  @Test
  void indexesSourceCodeOnlyWhenEnabled() throws Exception {
    List<RepositoryFileSelector.Candidate> selected =
        new RepositoryFileSelector(limits(), true).select(tree(), ref(), new ArrayList<>());

    assertThat(selected).extracting(RepositoryFileSelector.Candidate::path)
        .containsExactly("README.md", "docs/b.md", "docs/test/guia.md",
            "src/main/java/A.java", "zzz.md");
    assertThat(selected).filteredOn(candidate -> "src/main/java/A.java".equals(candidate.path()))
        .extracting(RepositoryFileSelector.Candidate::mediaType)
        .containsExactly("text/x-java-source");
  }

  @Test
  void rejectsUnsafePathsAndLimitsTheNumberOfFiles() throws Exception {
    RepositoryLimits oneFile = new RepositoryLimits(1, 10_000, 1_000, 10);
    List<RepositoryFile> manifest = new ArrayList<>();
    List<RepositoryFileSelector.Candidate> selected =
        new RepositoryFileSelector(oneFile, true).select(tree(), ref(), manifest);

    assertThat(selected).extracting(RepositoryFileSelector.Candidate::path)
        .containsExactly("README.md");
    assertThat(manifest).filteredOn(file -> "docs/b.md".equals(file.path()))
        .extracting(RepositoryFile::exclusionReason)
        .containsExactly("FILE_LIMIT_EXCEEDED");
    assertThat(manifest).filteredOn(file -> "node_modules/x.md".equals(file.path()))
        .extracting(RepositoryFile::exclusionReason)
        .containsExactly("EXCLUDED_DIRECTORY");
    assertThat(manifest).filteredOn(file -> "src/test/java/B.java".equals(file.path()))
        .extracting(RepositoryFile::exclusionReason)
        .containsExactly("EXCLUDED_DIRECTORY");
  }

  private static RepositoryLimits limits() {
    return new RepositoryLimits(200, 10_000, 100, 10);
  }

  private static RepositoryRef ref() {
    return new RepositoryRef("utn-frc", "apuntes", "main", "");
  }

  private static JsonNode tree() throws Exception {
    return JSON.readTree(TREE);
  }
}
