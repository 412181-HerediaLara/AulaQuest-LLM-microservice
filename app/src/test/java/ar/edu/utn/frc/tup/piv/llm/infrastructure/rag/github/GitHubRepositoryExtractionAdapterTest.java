package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag.github;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialRejectionException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositoryExtractionException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositoryLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositoryRef;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositorySnapshot;
import ar.edu.utn.frc.tup.piv.llm.infrastructure.rag.markdown.MarkdownExtractionAdapter;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class GitHubRepositoryExtractionAdapterTest {

  private static final String SHA = "abcdef1234567890abcdef1234567890abcdef12";
  private static WireMockServer wireMock;
  private GitHubRepositoryExtractionAdapter adapter;

  @BeforeAll
  static void startServer() {
    wireMock = new WireMockServer(options().dynamicPort());
    wireMock.start();
  }

  @AfterAll
  static void stopServer() {
    wireMock.stop();
  }

  @BeforeEach
  void setUp() {
    wireMock.resetAll();
    RepositoryProperties properties = new RepositoryProperties();
    properties.setApiBaseUrl(wireMock.baseUrl());
    properties.setTimeout(Duration.ofSeconds(5));
    adapter = new GitHubRepositoryExtractionAdapter(
        properties, new MarkdownExtractionAdapter(), mock(DocumentExtractionPort.class),
        new ObjectMapper());
    stubRepo();
    stubCommit();
  }

  @Test
  void extractsMarkdownAndKeepsPathAndRevision() {
    stubTree("""
        {"sha":"%s","truncated":false,"tree":[
          {"type":"blob","path":"docs/02-arquitectura/01-intro.md","sha":"b1","size":100},
          {"type":"blob","path":"docs/02-arquitectura/assets/capas.png","sha":"b2","size":10},
          {"type":"blob","path":"node_modules/lib/index.js","sha":"b3","size":10}
        ]}
        """.formatted(SHA));
    stubContent("docs/02-arquitectura/01-intro.md", "# Arquitectura\n\nTexto de la unidad.");

    RepositorySnapshot snapshot =
        adapter.extract("https://github.com/utn-frc/apuntes", "main",
            "docs/02-arquitectura", RepositoryLimits.DEFAULTS);

    assertThat(snapshot.commitSha()).isEqualTo(SHA);
    assertThat(snapshot.license()).isEqualTo("CC-BY-4.0");
    assertThat(snapshot.pages()).isNotEmpty();
    assertThat(snapshot.pages().get(0).sourcePath())
        .isEqualTo("docs/02-arquitectura/01-intro.md");
    assertThat(snapshot.pages().get(0).sourceRevision()).isEqualTo(SHA);
    assertThat(snapshot.files())
        .extracting(file -> file.path() + ":" + file.exclusionReason())
        .contains("docs/02-arquitectura/assets/capas.png:IMAGE_NOT_INDEXED",
            "node_modules/lib/index.js:EXCLUDED_DIRECTORY");
  }

  @Test
  void fallsBackToTheBlobApiWhenContentsIsEmpty() {
    stubTree("""
        {"sha":"%s","truncated":false,"tree":[
          {"type":"blob","path":"docs/02-arquitectura/01-intro.md","sha":"b1","size":100}
        ]}
        """.formatted(SHA));
    wireMock.stubFor(get(urlPathEqualTo(
        "/repos/utn-frc/apuntes/contents/docs/02-arquitectura/01-intro.md"))
        .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json")
            .withBody("{\"encoding\":\"none\",\"content\":\"\"}")));
    String markdown = "# Arquitectura\n\nContenido leído desde blobs.";
    wireMock.stubFor(get(urlPathEqualTo("/repos/utn-frc/apuntes/git/blobs/b1"))
        .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json")
            .withBody("{\"encoding\":\"base64\",\"content\":\""
                + Base64.getEncoder().encodeToString(
                    markdown.getBytes(StandardCharsets.UTF_8)) + "\"}")));

    RepositorySnapshot snapshot = adapter.extract(
        "https://github.com/utn-frc/apuntes", "main", "docs/02-arquitectura",
        RepositoryLimits.DEFAULTS);

    assertThat(snapshot.pages()).isNotEmpty();
    assertThat(snapshot.pages().get(0).text()).contains("Contenido leído desde blobs");
  }

  @Test
  void rejectsRepositoryOutsideTheRequestedPath() {
    stubTree("""
        {"sha":"%s","truncated":false,"tree":[
          {"type":"blob","path":"docs/01-otra/01-intro.md","sha":"b1","size":10}
        ]}
        """.formatted(SHA));

    RepositorySnapshot snapshot = adapter.extract("https://github.com/utn-frc/apuntes", "main",
        "docs/02-arquitectura", RepositoryLimits.DEFAULTS);

    assertThat(snapshot.pages()).isEmpty();
    assertThat(snapshot.files()).extracting(file -> file.exclusionReason())
        .contains("OUTSIDE_PATH");
  }

  @Test
  void mapsNotFoundToAPermanentFailure() {
    wireMock.stubFor(get(urlPathEqualTo("/repos/utn-frc/apuntes/commits/main"))
        .willReturn(aResponse().withStatus(404)));

    assertThatThrownBy(() -> adapter.extract(
        "https://github.com/utn-frc/apuntes", "main", "", RepositoryLimits.DEFAULTS))
        .isInstanceOf(RepositoryExtractionException.class)
        .satisfies(error -> assertThat(((RepositoryExtractionException) error).httpStatus())
            .isEqualTo(404));
  }

  @Test
  void mapsARateLimitedForbiddenTo429() {
    wireMock.stubFor(get(urlPathEqualTo("/repos/utn-frc/apuntes/commits/main"))
        .willReturn(aResponse().withStatus(403)
            .withHeader("x-ratelimit-remaining", "0")));

    assertThatThrownBy(() -> adapter.extract(
        "https://github.com/utn-frc/apuntes", "main", "", RepositoryLimits.DEFAULTS))
        .isInstanceOf(RepositoryExtractionException.class)
        .satisfies(error -> assertThat(((RepositoryExtractionException) error).httpStatus())
            .isEqualTo(429));
  }

  @Test
  void completesATruncatedTreeWithItsSubtrees() {
    String treePath = "/repos/utn-frc/apuntes/git/trees/" + SHA;
    wireMock.stubFor(get(urlEqualTo(treePath + "?recursive=1"))
        .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json")
            .withBody("{\"sha\":\"" + SHA + "\",\"truncated\":true,\"tree\":[]}")));
    wireMock.stubFor(get(urlEqualTo(treePath))
        .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json")
            .withBody("{\"sha\":\"" + SHA + "\",\"truncated\":false,\"tree\":["
                + "{\"type\":\"tree\",\"path\":\"docs\",\"sha\":\"t1\"}]}")));
    wireMock.stubFor(get(urlPathEqualTo("/repos/utn-frc/apuntes/git/trees/t1"))
        .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json")
            .withBody("{\"sha\":\"t1\",\"truncated\":false,\"tree\":["
                + "{\"type\":\"blob\",\"path\":\"docs/02-arquitectura/01-intro.md\","
                + "\"sha\":\"b1\",\"size\":10}]}")));
    stubContent("docs/02-arquitectura/01-intro.md", "# Arquitectura\n\nContenido.");

    RepositorySnapshot snapshot = adapter.extract(
        "https://github.com/utn-frc/apuntes", "main", "docs/02-arquitectura",
        RepositoryLimits.DEFAULTS);

    assertThat(snapshot.pages()).isNotEmpty();
  }

  @Test
  void failsWhenATruncatedTreeCannotBeCompleted() {
    stubTree("""
        {"sha":"%s","truncated":true,"tree":[]}
        """.formatted(SHA));

    assertThatThrownBy(() -> adapter.extract(
        "https://github.com/utn-frc/apuntes", "main", "", RepositoryLimits.DEFAULTS))
        .isInstanceOf(RepositoryExtractionException.class)
        .satisfies(error -> assertThat(((RepositoryExtractionException) error).httpStatus())
            .isEqualTo(404));
  }

  @Test
  void indexesTheSingleFileOfABlobLink() {
    stubTree("""
        {"sha":"%s","truncated":false,"tree":[
          {"type":"blob","path":"docs/apunte.md","sha":"b1","size":100},
          {"type":"blob","path":"docs/otro.md","sha":"b2","size":100}
        ]}
        """.formatted(SHA));
    stubContent("docs/apunte.md", "# Apunte\n\nTexto del archivo enlazado.");

    RepositorySnapshot snapshot = adapter.extract(
        "https://github.com/utn-frc/apuntes/blob/main/docs/apunte.md", null, null,
        RepositoryLimits.DEFAULTS);

    assertThat(snapshot.pages()).extracting(page -> page.sourcePath())
        .containsOnly("docs/apunte.md");
    assertThat(snapshot.files())
        .extracting(file -> file.path() + ":" + file.exclusionReason())
        .contains("docs/apunte.md:null", "docs/otro.md:OUTSIDE_PATH");
  }

  @Test
  void excludesAnUnreadableBinaryAndKeepsTheRest() throws IOException {
    DocumentExtractionPort unreadable = mock(DocumentExtractionPort.class);
    when(unreadable.extractTextWithPages(any())).thenThrow(new IOException("PDF cifrado"));
    RepositoryProperties properties = new RepositoryProperties();
    properties.setApiBaseUrl(wireMock.baseUrl());
    GitHubRepositoryExtractionAdapter withUnreadable = new GitHubRepositoryExtractionAdapter(
        properties, new MarkdownExtractionAdapter(), unreadable, new ObjectMapper());
    stubTree("""
        {"sha":"%s","truncated":false,"tree":[
          {"type":"blob","path":"docs/01-intro.md","sha":"b1","size":100},
          {"type":"blob","path":"docs/02-roto.pdf","sha":"b2","size":100}
        ]}
        """.formatted(SHA));
    stubContent("docs/01-intro.md", "# Intro\n\nTexto legible.");
    stubContent("docs/02-roto.pdf", "%PDF-1.7 roto");

    RepositorySnapshot snapshot = withUnreadable.extract(
        "https://github.com/utn-frc/apuntes", "main", "", RepositoryLimits.DEFAULTS);

    assertThat(snapshot.pages()).extracting(page -> page.sourcePath())
        .containsOnly("docs/01-intro.md");
    assertThat(snapshot.files())
        .extracting(file -> file.path() + ":" + file.exclusionReason())
        .contains("docs/02-roto.pdf:UNREADABLE_FILE");
  }

  @Test
  void aBinaryRejectedWithInvalidSourceDoesNotAbortTheSnapshot() throws IOException {
    // El extractor de producción no lanza IOException ante un PDF cifrado o de
    // tipo no permitido: lanza InvalidDocumentSourceException.
    DocumentExtractionPort unreadable = mock(DocumentExtractionPort.class);
    when(unreadable.extractTextWithPages(any()))
        .thenThrow(new ar.edu.utn.frc.tup.piv.llm.domain.rag.InvalidDocumentSourceException(
            "documento cifrado"));
    RepositoryProperties properties = new RepositoryProperties();
    properties.setApiBaseUrl(wireMock.baseUrl());
    GitHubRepositoryExtractionAdapter withUnreadable = new GitHubRepositoryExtractionAdapter(
        properties, new MarkdownExtractionAdapter(), unreadable, new ObjectMapper());
    stubTree("""
        {"sha":"%s","truncated":false,"tree":[
          {"type":"blob","path":"docs/01-intro.md","sha":"b1","size":100},
          {"type":"blob","path":"docs/02-roto.pdf","sha":"b2","size":100}
        ]}
        """.formatted(SHA));
    stubContent("docs/01-intro.md", "# Intro\n\nTexto legible.");
    stubContent("docs/02-roto.pdf", "%PDF-1.7 roto");

    RepositorySnapshot snapshot = withUnreadable.extract(
        "https://github.com/utn-frc/apuntes", "main", "", RepositoryLimits.DEFAULTS);

    assertThat(snapshot.pages()).extracting(page -> page.sourcePath())
        .containsOnly("docs/01-intro.md");
    assertThat(snapshot.files())
        .extracting(file -> file.path() + ":" + file.exclusionReason())
        .contains("docs/02-roto.pdf:UNREADABLE_FILE");
  }

  @Test
  void minifiedCodeFilesAreExcludedWithCodeFileMinified() {
    RepositoryProperties properties = new RepositoryProperties();
    properties.setApiBaseUrl(wireMock.baseUrl());
    properties.setTimeout(Duration.ofSeconds(5));
    properties.setIndexSourceCode(true);
    GitHubRepositoryExtractionAdapter codeAdapter = new GitHubRepositoryExtractionAdapter(
        properties, new MarkdownExtractionAdapter(), mock(DocumentExtractionPort.class),
        new ObjectMapper());

    stubTree("""
        {"sha":"%s","truncated":false,"tree":[
          {"type":"blob","path":"src/index.js","sha":"b1","size":2500},
          {"type":"blob","path":"src/app.js","sha":"b2","size":100}
        ]}
        """.formatted(SHA));
    String minifiedContent = "var a=1;" + "x".repeat(2005) + "var b=2;";
    stubContent("src/index.js", minifiedContent);
    stubContent("src/app.js", "console.log('normal');\n");

    RepositorySnapshot snapshot = codeAdapter.extract(
        "https://github.com/utn-frc/apuntes", "main", "", RepositoryLimits.DEFAULTS);

    assertThat(snapshot.pages()).extracting(page -> page.sourcePath())
        .containsOnly("src/app.js");
    assertThat(snapshot.files())
        .extracting(file -> file.path() + ":" + file.exclusionReason())
        .contains("src/index.js:CODE_FILE_MINIFIED", "src/app.js:null");
  }

  @Test
  void rejectedBinaryFilesAreRecordedWithRejectionReason() throws Exception {
    DocumentExtractionPort rejecting = mock(DocumentExtractionPort.class);
    when(rejecting.extractTextWithPages(any()))
        .thenThrow(new MaterialRejectionException("PPT_SLIDES_LOW_TEXT", "Sin texto"));
    RepositoryProperties properties = new RepositoryProperties();
    properties.setApiBaseUrl(wireMock.baseUrl());
    GitHubRepositoryExtractionAdapter adapter = new GitHubRepositoryExtractionAdapter(
        properties, new MarkdownExtractionAdapter(), rejecting, new ObjectMapper());

    stubTree("""
        {"sha":"%s","truncated":false,"tree":[
          {"type":"blob","path":"slides.pptx","sha":"b1","size":100}
        ]}
        """.formatted(SHA));
    stubContent("slides.pptx", "bytes");

    RepositorySnapshot snapshot = adapter.extract(
        "https://github.com/utn-frc/apuntes", "main", "", RepositoryLimits.DEFAULTS);

    assertThat(snapshot.files())
        .extracting(file -> file.path() + ":" + file.exclusionReason())
        .contains("slides.pptx:PPT_SLIDES_LOW_TEXT");
  }

  private static void stubRepo() {
    wireMock.stubFor(get(urlPathEqualTo("/repos/utn-frc/apuntes"))
        .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json")
            .withBody("{\"license\":{\"spdx_id\":\"CC-BY-4.0\"}}")));
  }

  private static void stubCommit() {
    wireMock.stubFor(get(urlPathEqualTo("/repos/utn-frc/apuntes/commits/main"))
        .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json")
            .withBody("{\"sha\":\"" + SHA + "\"}")));
  }

  private static void stubTree(String body) {
    wireMock.stubFor(get(urlPathEqualTo("/repos/utn-frc/apuntes/git/trees/" + SHA))
        .withQueryParam("recursive", com.github.tomakehurst.wiremock.client.WireMock.equalTo("1"))
        .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json")
            .withBody(body)));
  }

  private static void stubContent(String path, String markdown) {
    String encoded = Base64.getEncoder()
        .encodeToString(markdown.getBytes(StandardCharsets.UTF_8));
    wireMock.stubFor(get(urlPathEqualTo("/repos/utn-frc/apuntes/contents/" + path))
        .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json")
            .withBody("{\"encoding\":\"base64\",\"content\":\"" + encoded + "\"}")));
  }
}
