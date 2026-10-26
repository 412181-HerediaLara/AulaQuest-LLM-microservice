package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.AiProviderAdapter;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderDescriptor;
import java.util.List;

/** Catálogo de adaptadores de proveedor instalados en el AI Gateway. */
public interface ProviderCatalogPort {
  /** Obtiene el adaptador instalado para una clave de proveedor.
   * @param providerKey clave del proveedor.
   * @return el adaptador instalado.
   * @throws ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException
   *     si la clave es inválida o no hay adaptador */
  AiProviderAdapter required(String providerKey);

  /** Lista los descriptores de todos los adaptadores instalados, ordenados por clave.
   * @return los descriptores instalados. */
  List<ProviderDescriptor> descriptors();
}
