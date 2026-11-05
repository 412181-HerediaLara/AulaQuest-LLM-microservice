package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.market;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import java.io.IOException;

/** Rejects fractional or textual quantities before Jackson can coerce them
 * to an integer. Economic range and scale remain application invariants. */
public final class WholeCreditsDeserializer extends JsonDeserializer<Long> {
  /** Jackson's exact numeric target for input mismatch reporting. */
  private final Class<Long> valueType;

  /** Creates the stateless deserializer with its declared numeric target. */
  public WholeCreditsDeserializer() {
    this.valueType = Long.class;
  }

  @Override
  public Class<Long> handledType() {
    return valueType;
  }

  @Override
  public Long deserialize(JsonParser parser, DeserializationContext context) throws IOException {
    if (!parser.hasToken(JsonToken.VALUE_NUMBER_INT)) {
      return context.reportInputMismatch(valueType, "Whole credit integer required");
    }
    return parser.getLongValue();
  }

  @Override
  public Long getNullValue(DeserializationContext context) {
    // Preserve the existing primitive default: authorization still runs first,
    // then the application rejects zero/missing quantities without mutation.
    return 0L;
  }
}
