package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.DownloadedObject;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ObjectDownloadException;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation;
import software.amazon.awssdk.core.checksums.ResponseChecksumValidation;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadBucketRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;

/** Integración S3 real contra Garage aislado para la futura ingesta por referencia. */
@Testcontainers(disabledWithoutDocker = true)
class ObjectStorageGarageIT {
  private static final int S3_PORT = 3900;
  private static final String BUCKET = "course-materials";
  private static final String REGION = "garage";
  private static final String ACCESS_KEY = "garage-test-access-key";
  private static final String SECRET_KEY =
      "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
  private static final String RPC_SECRET =
      "abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789";
  private static final Duration READY_TIMEOUT = Duration.ofSeconds(20);
  private static final long RETRY_DELAY_NANOS = Duration.ofMillis(100).toNanos();
  private static final Network NETWORK = Network.newNetwork();

  @Container
  static final GenericContainer<?> GARAGE =
      new GenericContainer<>(DockerImageName.parse("dxflrs/garage:v2.3.0"))
          .withNetwork(NETWORK)
          .withNetworkAliases("garage")
          .withExposedPorts(S3_PORT)
          .withEnv("GARAGE_RPC_SECRET", RPC_SECRET)
          .withEnv("GARAGE_DEFAULT_ACCESS_KEY", ACCESS_KEY)
          .withEnv("GARAGE_DEFAULT_SECRET_KEY", SECRET_KEY)
          .withEnv("GARAGE_DEFAULT_BUCKET", BUCKET)
          .withCopyFileToContainer(
              MountableFile.forClasspathResource("garage/garage-it.toml"), "/etc/garage.toml")
          .withCreateContainerCmdModifier(command -> command.withEntrypoint("/garage"))
          .withCommand("server", "--single-node", "--default-bucket")
          .waitingFor(Wait.forListeningPort());

  private final List<String> uploadedKeys = new ArrayList<>();
  private static S3Client s3;
  private static S3Presigner presigner;

  @BeforeAll
  static void startS3Clients() {
    URI endpoint = endpoint();
    StaticCredentialsProvider credentials =
        StaticCredentialsProvider.create(AwsBasicCredentials.create(ACCESS_KEY, SECRET_KEY));
    S3Configuration configuration =
        S3Configuration.builder().pathStyleAccessEnabled(true).chunkedEncodingEnabled(false).build();
    s3 =
        S3Client.builder()
            .endpointOverride(endpoint)
            .region(Region.of(REGION))
            .credentialsProvider(credentials)
            .serviceConfiguration(configuration)
            .requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
            .responseChecksumValidation(ResponseChecksumValidation.WHEN_REQUIRED)
            .build();
    presigner =
        S3Presigner.builder()
            .endpointOverride(endpoint)
            .region(Region.of(REGION))
            .credentialsProvider(credentials)
            .serviceConfiguration(configuration)
            .build();
    awaitDefaultBucket();
  }

  @AfterAll
  static void closeS3Clients() {
    if (presigner != null) {
      presigner.close();
    }
    if (s3 != null) {
      s3.close();
    }
  }

  @AfterEach
  void removeUploadedObjects() {
    for (String key : uploadedKeys) {
      s3.deleteObject(DeleteObjectRequest.builder().bucket(BUCKET).key(key).build());
    }
  }

  @Test
  @DisplayName("Garage almacena un PDF y sirve una URL GET prefirmada con los mismos bytes")
  void uploadsAndDownloadsAPresignedPdf() throws Exception {
    byte[] pdf = fixturePdf();
    String key = "it/" + UUID.randomUUID() + "/fixture.pdf";
    uploadedKeys.add(key);

    s3.putObject(PutObjectRequest.builder().bucket(BUCKET).key(key).build(), RequestBody.fromBytes(pdf));

    ResponseBytes<?> stored =
        s3.getObjectAsBytes(GetObjectRequest.builder().bucket(BUCKET).key(key).build());
    assertThat(stored.asByteArray()).isEqualTo(pdf);

    URI url = presignedGet(key);
    assertThat(url.getHost()).isEqualTo(GARAGE.getHost());
    assertThat(url.getPort()).isEqualTo(GARAGE.getMappedPort(S3_PORT));

    HttpResponse<byte[]> response =
        HttpClient.newHttpClient()
            .send(HttpRequest.newBuilder(url).GET().build(), HttpResponse.BodyHandlers.ofByteArray());

    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(response.body()).isEqualTo(pdf);
  }

  @Test
  @DisplayName("Garage devuelve 404 para una key inexistente firmada")
  void returnsNotFoundForAPresignedMissingObject() throws Exception {
    URI url = presignedGet("it/" + UUID.randomUUID() + "/missing.pdf");

    HttpResponse<byte[]> response =
        HttpClient.newHttpClient()
            .send(HttpRequest.newBuilder(url).GET().build(), HttpResponse.BodyHandlers.ofByteArray());

    assertThat(response.statusCode()).isEqualTo(404);
  }

  @Test
  @DisplayName("El adaptador descarga un PDF de Garage mediante URL prefirmada")
  void downloadsAPresignedPdfThroughTheAdapter() throws Exception {
    byte[] pdf = fixturePdf();
    String key = "it/" + UUID.randomUUID() + "/adapter.pdf";
    uploadedKeys.add(key);
    s3.putObject(PutObjectRequest.builder().bucket(BUCKET).key(key).build(), RequestBody.fromBytes(pdf));

    DownloadedObject downloaded =
        adapter(pdf.length + 1L).download(presignedGet(key).toString(), "tp", "req");

    assertThat(downloaded.bytes()).isEqualTo(pdf);
    assertThat(downloaded.sha256()).hasSize(64);
  }

  @Test
  @DisplayName("El adaptador conserva el 404 de una key inexistente de Garage")
  void reportsGarageNotFoundThroughTheAdapter() {
    assertThatThrownBy(
            () ->
                adapter(1024)
                    .download(
                        presignedGet("it/" + UUID.randomUUID() + "/missing-adapter.pdf").toString(),
                        null,
                        null))
        .isInstanceOfSatisfying(
            ObjectDownloadException.class,
            exception -> assertThat(exception.httpStatus()).isEqualTo(404));
  }

  @Test
  @DisplayName("El adaptador limita una descarga real de Garage antes de devolver el cuerpo")
  void rejectsAGarageObjectThatExceedsTheConfiguredLimit() throws Exception {
    byte[] pdf = fixturePdf();
    String key = "it/" + UUID.randomUUID() + "/oversized.pdf";
    uploadedKeys.add(key);
    s3.putObject(PutObjectRequest.builder().bucket(BUCKET).key(key).build(), RequestBody.fromBytes(pdf));

    assertThatThrownBy(() -> adapter(pdf.length - 1L).download(presignedGet(key).toString(), null, null))
        .isInstanceOfSatisfying(
            ObjectDownloadException.class,
            exception -> assertThat(exception.httpStatus()).isEqualTo(413));
  }

  @Test
  @DisplayName("El adaptador rechaza una URL real de Garage fuera de la allowlist")
  void rejectsAGarageUrlOutsideTheAllowlist() {
    PresignedObjectDownloadAdapter strictAdapter = new PresignedObjectDownloadAdapter("", 5000, 1024);

    assertThatThrownBy(
            () ->
                strictAdapter.download(
                    presignedGet("it/" + UUID.randomUUID() + "/not-allowed.pdf").toString(), null, null))
        .isInstanceOfSatisfying(
            ObjectDownloadException.class,
            exception -> assertThat(exception.httpStatus()).isEqualTo(400));
  }

  private static URI endpoint() {
    return URI.create("http://" + GARAGE.getHost() + ":" + GARAGE.getMappedPort(S3_PORT));
  }

  private static URI presignedGet(String key) {
    return URI.create(
        presigner
            .presignGetObject(
                GetObjectPresignRequest.builder()
                    .signatureDuration(Duration.ofMinutes(5))
                    .getObjectRequest(GetObjectRequest.builder().bucket(BUCKET).key(key).build())
                    .build())
            .url()
            .toString());
  }

  private static PresignedObjectDownloadAdapter adapter(long maxBytes) {
    String allowedHost = GARAGE.getHost() + ":" + GARAGE.getMappedPort(S3_PORT);
    return new PresignedObjectDownloadAdapter(allowedHost, 5000, maxBytes);
  }

  private static void awaitDefaultBucket() {
    Instant deadline = Instant.now().plus(READY_TIMEOUT);
    RuntimeException lastFailure = null;
    while (Instant.now().isBefore(deadline)) {
      try {
        s3.headBucket(HeadBucketRequest.builder().bucket(BUCKET).build());
        return;
      } catch (RuntimeException failure) {
        lastFailure = failure;
        LockSupport.parkNanos(RETRY_DELAY_NANOS);
      }
    }
    throw new IllegalStateException("Garage no dejó disponible el bucket de prueba", lastFailure);
  }

  private static byte[] fixturePdf() throws IOException {
    try (InputStream input =
        ObjectStorageGarageIT.class.getResourceAsStream("/rag/fixtures/garage-it.pdf")) {
      if (input == null) {
        throw new IllegalStateException("No se encontró el fixture PDF de Garage");
      }
      return input.readAllBytes();
    }
  }
}
