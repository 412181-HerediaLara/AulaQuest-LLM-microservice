package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.AiProviderAdapter;
import com.fasterxml.jackson.databind.ObjectMapper;

/** Crea el adaptador OpenAI-compatible real para los tests que graban contra un proveedor (su constructor es
 * de paquete: en la app lo crea la autoconfiguración). */
public final class OpenAiCompatibleTestAdapters {

  private OpenAiCompatibleTestAdapters() { }

  /** @param json lector JSON
   * @return el adaptador con su transporte HTTP real */
  public static AiProviderAdapter real(ObjectMapper json) {
    return new OpenAiCompatibleProviderAdapter(json);
  }
}
