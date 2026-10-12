package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassifierInput;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ContextMessage;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusCase;

/** Lo que recibe un proveedor cuando se le pregunta por un caso del corpus
 * (MOD-H10b) y la huella con la que se guarda su respuesta. */
public final class CorpusRequests {

  private CorpusRequests() { }

  /** @param one caso del corpus
   * @return el pedido al proveedor: candidato y contexto, sin curso ni rol */
  public static ClassificationRequest of(CorpusCase one) {
    return new ClassificationRequest(
        one.candidate(),
        one.context().stream()
            .map(m -> new ContextMessage(m.position(), m.senderId(), m.text()))
            .toList(),
        "",
        "");
  }

  /** @param one caso del corpus
   * @return la huella de lo que recibe el proveedor, la clave del caché */
  public static String hashOf(CorpusCase one) {
    return ClassifierInput.contentHash(of(one));
  }
}
