package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.HtmlExtractionException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.UrlExtractionPort;
import org.junit.jupiter.api.Test;

class RagLinkCheckServiceTest {
  private static final String URL = "https://www.freecodecamp.org/";

  private final UrlExtractionPort pages = mock(UrlExtractionPort.class);
  private final RagLinkCheckService service = new RagLinkCheckService(pages);

  @Test
  void aPageWithTextIsReadable() {
    when(pages.extractMainText(URL)).thenReturn("JavaScript es un lenguaje");

    var result = service.check(URL);

    assertThat(result.readable()).isTrue();
    assertThat(result.diagnostic()).isNull();
  }

  @Test
  void aJavaScriptPageGivesTheSameDiagnosticAsTheIndexing() {
    when(pages.extractMainText(URL)).thenThrow(new HtmlExtractionException(URL, 200,
        new IllegalStateException("SPA_REQUIRES_JAVASCRIPT: El enlace requiere ejecucion de JavaScript.")));

    var result = service.check(URL);

    assertThat(result.readable()).isFalse();
    assertThat(result.diagnostic().reason()).isEqualTo("INVALID_FILE");
    assertThat(result.diagnostic().subReason()).isEqualTo("SPA_REQUIRES_JAVASCRIPT");
    assertThat(result.diagnostic().humanHint()).contains("JavaScript");
  }

  @Test
  void aPageThatAnswersWithoutTextSaysSoInsteadOfUnreachable() {
    when(pages.extractMainText(URL)).thenThrow(
        new HtmlExtractionException(URL, 200, new IllegalStateException("Sin texto")));

    var result = service.check(URL);

    assertThat(result.readable()).isFalse();
    assertThat(result.diagnostic().reason()).isEqualTo("INVALID_FILE");
    assertThat(result.diagnostic().subReason()).isEqualTo(RagLinkCheckService.SUB_PAGE_WITHOUT_TEXT);
    assertThat(result.diagnostic().humanHint()).isEqualTo(RagLinkCheckService.HINT_PAGE_WITHOUT_TEXT);
  }

  @Test
  void aServerErrorIsUnreachable() {
    when(pages.extractMainText(URL)).thenThrow(new HtmlExtractionException(URL, 503));

    var result = service.check(URL);

    assertThat(result.readable()).isFalse();
    assertThat(result.diagnostic().reason()).isEqualTo("OBJECT_NOT_FOUND");
    assertThat(result.diagnostic().subReason()).isEqualTo("SOURCE_UNREACHABLE");
  }

  @Test
  void aPageBehindALoginIsAccessDenied() {
    when(pages.extractMainText(URL)).thenThrow(new HtmlExtractionException(URL, 403));

    var result = service.check(URL);

    assertThat(result.readable()).isFalse();
    assertThat(result.diagnostic().reason()).isEqualTo("OBJECT_ACCESS_DENIED");
    assertThat(result.diagnostic().subReason()).isEqualTo("SOURCE_ACCESS_DENIED");
  }

  @Test
  void aPrivateDestinationRejectedByTheGuardIsNotFetched() {
    when(pages.extractMainText("http://10.0.0.1/")).thenThrow(new HtmlExtractionException("http://10.0.0.1/", 400,
        new IllegalArgumentException("Destino no público")));

    var result = service.check("http://10.0.0.1/");

    assertThat(result.readable()).isFalse();
    assertThat(result.diagnostic().reason()).isEqualTo("OBJECT_ACCESS_DENIED");
  }

  @Test
  void anUnexpectedFailureIsNotHiddenAsAnUnreadableLink() {
    when(pages.extractMainText(URL)).thenThrow(new IllegalStateException("boom"));

    assertThatThrownBy(() -> service.check(URL)).isInstanceOf(IllegalStateException.class);
  }
}
