package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.credits;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.consumption.InvalidConsumptionParameterException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import org.junit.jupiter.api.Test;

/** El cursor nunca sustituye autorización y rechaza estados futuros o mal formados. */
class CreditPageCursorTest {
  @Test
  void roundTripKeepsWatermarkAndRejectsOtherFiltersFutureDatesOrMalformedInput() {
    Instant now = Instant.parse("2026-10-23T14:00:00Z");
    String binding = CreditPageCursor.binding("account|MOVEMENTS|period");
    var position = new CreditPageCursor.Position(now, now.minusSeconds(1), "entry:test");
    String encoded = CreditPageCursor.encode(binding, position);
    assertThat(CreditPageCursor.decode(encoded, binding, now)).isEqualTo(position);
    assertThat(CreditPageCursor.decode(null, binding, now).watermark()).isEqualTo(now);
    assertThatThrownBy(() -> CreditPageCursor.decode(encoded, "other", now))
        .isInstanceOf(InvalidConsumptionParameterException.class);
    assertThatThrownBy(() -> CreditPageCursor.decode(encoded, binding, now.minusSeconds(2)))
        .isInstanceOf(InvalidConsumptionParameterException.class);
    String afterWatermark = CreditPageCursor.encode(binding, new CreditPageCursor.Position(now, now.plusSeconds(1), "test"));
    assertThatThrownBy(() -> CreditPageCursor.decode(afterWatermark, binding, now))
        .isInstanceOf(InvalidConsumptionParameterException.class);
    for (String malformed : new String[] {"", "%%%", "a".repeat(2049), base64("1|" + binding + "|bad|bad|id"),
        base64("2|" + binding + "|" + now + "|" + now + "|id"), base64("1|" + binding + "|" + now + "|" + now + "|")}) {
      assertThatThrownBy(() -> CreditPageCursor.decode(malformed, binding, now))
          .isInstanceOf(InvalidConsumptionParameterException.class);
    }
  }

  private static String base64(String value) {
    return Base64.getUrlEncoder().withoutPadding().encodeToString(value.getBytes(StandardCharsets.UTF_8));
  }
}
