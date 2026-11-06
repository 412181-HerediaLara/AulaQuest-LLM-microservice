package ar.edu.utn.frc.tup.piv.llm.application.worker;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseOrganizationQueryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.CourseContentPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialStagingPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ObjectDownloadException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagJobState;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import ar.edu.utn.frc.tup.piv.llm.infrastructure.rag.PresignedObjectDownloadAdapter;
import com.github.tomakehurst.wiremock.WireMockServer;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class LegacyPresignedFileSecurityTest {

  @Test
  void legacyAbsoluteUrlEnforcesTheRealDownloadAllowlistAndByteLimit() {
    WireMockServer server = new WireMockServer(options().dynamicPort());
    server.start();
    try {
      server.stubFor(get(urlEqualTo("/file.pdf?sig=1"))
          .willReturn(aResponse().withStatus(200).withBody("%PDF-1.7 oversized body")));
      RagIngestionJob job = new RagIngestionJob(
          new RagIngestionJob.Identity(UUID.randomUUID(), UUID.randomUUID()),
          new RagIngestionJob.Source("file", SourceType.FILE, server.baseUrl() + "/file.pdf?sig=1",
              null, 1, new RagIngestionJob.Correlation("tp", "req")),
          new RagIngestionJob.Progress(RagJobState.RUNNING, 0, null, null));
      MaterialStagingPort staging = mock(MaterialStagingPort.class);
      when(staging.get(MaterialStagingPort.key(job.contentId(), job.version())))
          .thenReturn(Optional.empty());
      CourseContentPort gateway = mock(CourseContentPort.class);
      DocumentExtractionPort documents = mock(DocumentExtractionPort.class);
      var sources = new RagIngestionJobWorker.Extractors.Documents(documents, null, null);
      var owners = mock(CourseOrganizationQueryPort.class);
      var denied = new FileMaterialExtractor(sources, gateway, owners,
          new MaterialFetcher(new PresignedObjectDownloadAdapter("", 5000, 5), staging),
          1024, Duration.ofSeconds(1));
      assertThatThrownBy(() -> denied.extract(job)).isInstanceOf(ObjectDownloadException.class)
          .hasFieldOrPropertyWithValue("status", 400);
      server.verify(0, getRequestedFor(urlEqualTo("/file.pdf?sig=1")));
      var bounded = new FileMaterialExtractor(sources, gateway, owners,
          new MaterialFetcher(new PresignedObjectDownloadAdapter("localhost:" + server.port(), 5000, 5), staging),
          1024, Duration.ofSeconds(1));
      assertThatThrownBy(() -> bounded.extract(job)).isInstanceOf(ObjectDownloadException.class)
          .hasFieldOrPropertyWithValue("status", 413);
      verifyNoInteractions(gateway, documents);
    } finally {
      server.stop();
    }
  }
}
