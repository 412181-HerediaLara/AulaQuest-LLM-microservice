package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.gateway;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.SerializerProvider;
import com.fasterxml.jackson.databind.ser.std.StdSerializer;
import java.io.IOException;
import java.math.BigDecimal;

/** Escribe un BigDecimal como numero JSON en notacion plana.
 * Sin esto, 0.00000000 sale como 0E-8 y 0.00000012 como 1.2E-7. */
public class PlainDecimalSerializer extends StdSerializer<BigDecimal> {
  /** Version de serializacion. */
  private static final long serialVersionUID = 1L;

  /** Sin estado: Jackson crea la instancia por reflexion. */
  public PlainDecimalSerializer() {
    super(BigDecimal.class);
  }

  /** {@inheritDoc} */
  @Override
  public void serialize(
      BigDecimal value, JsonGenerator generator, SerializerProvider provider)
      throws IOException {
    generator.writeNumber(value.toPlainString());
  }
}
