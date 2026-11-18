package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.HtmlDocumentExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.UrlExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VideoTranscriptPort;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Builds the grouped readers {@link NotebookIngestionWorker} receives. */
@Configuration
@ConditionalOnProperty(prefix = "llm.agent.notebook", name = "enabled", havingValue = "true")
public class NotebookIngestionWorkerConfig {

  /** @param pages web page reader, resolved lazily because it can be disabled
   * @param videos video transcript reader, resolved lazily because it can be disabled
   * @param html reader of HTML files and notes
   * @return the readers of pages, videos and HTML documents */
  @Bean
  public NotebookIngestionWorker.Extractors notebookIngestionExtractors(
      ObjectProvider<UrlExtractionPort> pages,
      ObjectProvider<VideoTranscriptPort> videos,
      HtmlDocumentExtractionPort html) {
    return new NotebookIngestionWorker.Extractors(pages, videos, html);
  }
}
