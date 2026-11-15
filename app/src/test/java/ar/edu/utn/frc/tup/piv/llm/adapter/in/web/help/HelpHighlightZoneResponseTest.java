package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.help;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpHighlightZone;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpStepImage;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class HelpHighlightZoneResponseTest {

  @Test
  void theWebZoneCopiesTheDomainZone() {
    HelpHighlightZoneResponse response = HelpHighlightZoneResponse.fromDomain(
        new HelpHighlightZone(1.5, 2, 3.25, 4));

    assertThat(response).isEqualTo(new HelpHighlightZoneResponse(1.5, 2, 3.25, 4));
  }

  @Test
  void theImageResponseSerializesTheZonesWithTheSameJson() throws Exception {
    UUID id = UUID.randomUUID();
    HelpStepImageResponse response = HelpStepImageResponse.fromDomain(
        new HelpStepImage(id, "alt", List.of(new HelpHighlightZone(1, 2, 3, 4)), 800, 600));

    assertThat(new ObjectMapper().writeValueAsString(response)).isEqualTo(
        "{\"id\":\"" + id + "\",\"alt\":\"alt\",\"width\":800,\"height\":600,"
            + "\"zones\":[{\"x\":1.0,\"y\":2.0,\"width\":3.0,\"height\":4.0}]}");
  }

  @Test
  void aMissingImageHasNoResponse() {
    assertThat(HelpStepImageResponse.fromDomain(null)).isNull();
  }
}
