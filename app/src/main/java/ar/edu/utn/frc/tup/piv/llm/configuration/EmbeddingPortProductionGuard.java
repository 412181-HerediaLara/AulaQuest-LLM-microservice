package ar.edu.utn.frc.tup.piv.llm.configuration;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.FakeEmbeddingAdapter;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingPort;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Fuera de los perfiles de laboratorio y prueba, el RAG nunca puede quedar
 * con embeddings falsos: si no hay un {@link EmbeddingPort} o el que se
 * resuelve es {@link FakeEmbeddingAdapter}, el arranque falla con un mensaje
 * explícito en vez de indexar y buscar con vectores sin significado
 * (registro de integración main→dev, pendiente 1). */
@Component
@Profile("!dev & !test")
public class EmbeddingPortProductionGuard implements SmartInitializingSingleton {
  /** Puerto de embeddings que usará el servicio, resuelto al terminar el
   * arranque de los singletons. */
  private final ObjectProvider<EmbeddingPort> ports;

  /** @param portsParam proveedor del puerto de embeddings configurado */
  public EmbeddingPortProductionGuard(ObjectProvider<EmbeddingPort> portsParam) {
    this.ports = portsParam;
  }

  /** @throws IllegalStateException si no hay puerto de embeddings real */
  @Override
  public void afterSingletonsInstantiated() {
    EmbeddingPort port = ports.getIfAvailable();
    if (port == null) {
      throw new IllegalStateException(
          "No hay un EmbeddingPort configurado: el RAG no puede indexar ni buscar sin un"
              + " adaptador real de embeddings");
    }
    if (port instanceof FakeEmbeddingAdapter) {
      throw new IllegalStateException(
          "El EmbeddingPort activo es FakeEmbeddingAdapter, que solo se admite con los perfiles"
              + " dev/test: en este perfil los embeddings del RAG serían falsos");
    }
  }
}
