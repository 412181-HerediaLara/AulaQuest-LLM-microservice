package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookSourcePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookSourcePort.Content;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookSourcePort.NewSource;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookSourcePort.Trace;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.NotebookSettings;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookFileLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSource;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceKind;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceState;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookUploads;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.OutboundUrlGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.YouTubeUrl;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

/** Las fuentes propias del alumno en el cuaderno de un curso: las suma, las
 * lista, las renombra, las reintenta y las borra. Son privadas de cada alumno
 * y sumarlas no gasta créditos ni preguntas: la lectura la hace el worker con
 * el modelo de embeddings de la cohorte. */
@Service
public class NotebookSourceService {
  /** Fuentes propias, siempre acotadas por curso y alumno. */
  private final NotebookSourcePort sources;
  /** Límites del cuaderno. */
  private final NotebookSettings settings;
  /** Exige que una dirección sea pública (SSRF); falla con una excepción si no. */
  private final Function<String, URI> publicUrls;
  /** Transacción del alta: solo el tramo con lock, nunca la lectura del archivo. */
  private final TransactionOperations transactions;
  /** Topes de archivos que fija el docente del curso. */
  private final NotebookFileGate files;

  /** @param sourcesParam fuentes propias
   * @param settingsParam límites del cuaderno
   * @param managerParam transacciones del datasource propio
   * @param filesParam topes de archivos del curso */
  @Autowired
  public NotebookSourceService(NotebookSourcePort sourcesParam, NotebookSettings settingsParam,
      PlatformTransactionManager managerParam, NotebookFileGate filesParam) {
    this(sourcesParam, settingsParam, OutboundUrlGuard::requirePublicHttpUrl,
        new TransactionTemplate(managerParam), filesParam);
  }

  /** @param sourcesParam fuentes propias
   * @param settingsParam límites del cuaderno
   * @param publicUrlsParam validación de direcciones públicas
   * @param transactionsParam transacción del alta
   * @param filesParam topes de archivos del curso */
  NotebookSourceService(NotebookSourcePort sourcesParam, NotebookSettings settingsParam,
      Function<String, URI> publicUrlsParam, TransactionOperations transactionsParam,
      NotebookFileGate filesParam) {
    this.sources = sourcesParam;
    this.settings = settingsParam;
    this.publicUrls = publicUrlsParam;
    this.transactions = transactionsParam;
    this.files = filesParam;
  }

  /** @param courseCohortId curso
   * @return los topes de archivos que rigen para sus alumnos */
  public NotebookFileLimits fileLimits(UUID courseCohortId) {
    return files.limits(courseCohortId);
  }

  /** @param courseCohortId curso
   * @param student alumno autenticado
   * @return sus fuentes propias */
  public List<NotebookSource> list(UUID courseCohortId, CallerIdentity student) {
    return sources.list(courseCohortId, student.delegatedUserId());
  }

  /** @param courseCohortId curso
   * @param student alumno autenticado
   * @return IDs de las fuentes propias que están listas para responder */
  public java.util.Set<UUID> readySourceIds(UUID courseCohortId, CallerIdentity student) {
    return sources.list(courseCohortId, student.delegatedUserId()).stream()
        .filter(s -> s.state() == NotebookSourceState.READY)
        .map(NotebookSource::id)
        .collect(java.util.stream.Collectors.toSet());
  }

  /** Suma un archivo. El mismo contenido dos veces da la fuente que ya está.
   * @param courseCohortId curso
   * @param student alumno autenticado
   * @param fileName nombre del archivo
   * @param bytes contenido
   * @return la fuente, en cola para leerse */
  public NotebookSource addFile(UUID courseCohortId, CallerIdentity student, String fileName,
      byte[] bytes) {
    String mediaType = NotebookUploads.mediaTypeOf(fileName).orElseThrow(() -> unsupported(
        "Este tipo de archivo no se puede usar como fuente"));
    if (bytes == null || bytes.length == 0) {
      throw unsupported("El archivo está vacío");
    }
    files.requireSize(courseCohortId, bytes.length);
    return add(courseCohortId, student, NotebookSourceKind.FILE,
        NotebookUploads.displayName(fileName), null, new Content(sha256(bytes), mediaType, bytes));
  }

  /** Suma una página web o un video de YouTube.
   * @param courseCohortId curso
   * @param student alumno autenticado
   * @param url dirección pública
   * @return la fuente, en cola para leerse */
  public NotebookSource addLink(UUID courseCohortId, CallerIdentity student, String url) {
    URI uri = publicUri(url);
    NotebookSourceKind kind = YouTubeUrl.isSupported(uri.toString())
        ? NotebookSourceKind.VIDEO : NotebookSourceKind.LINK;
    String address = uri.getHost() + (uri.getPath() == null ? "" : uri.getPath());
    String name = address.length() > NotebookUploads.MAX_NAME_CHARS
        ? address.substring(0, NotebookUploads.MAX_NAME_CHARS) : address;
    return add(courseCohortId, student, kind, name, uri.toString(),
        new Content(sha256(uri.toString().getBytes(StandardCharsets.UTF_8)), null, null));
  }

  /** @param courseCohortId curso
   * @param student alumno autenticado
   * @param sourceId fuente
   * @return la fuente, con su estado */
  public NotebookSource get(UUID courseCohortId, CallerIdentity student, UUID sourceId) {
    return find(courseCohortId, student, sourceId);
  }

  /** @param courseCohortId curso
   * @param student alumno autenticado
   * @param sourceId fuente
   * @param name nuevo nombre
   * @return la fuente renombrada */
  public NotebookSource rename(UUID courseCohortId, CallerIdentity student, UUID sourceId,
      String name) {
    String clean = NotebookUploads.displayName(name);
    if (!sources.rename(sourceId, courseCohortId, student.delegatedUserId(), clean)) {
      throw notFound(sourceId);
    }
    return find(courseCohortId, student, sourceId);
  }

  /** Vuelve a leer una fuente que falló por algo que puede pasar.
   * @param courseCohortId curso
   * @param student alumno autenticado
   * @param sourceId fuente
   * @return la fuente, de nuevo en cola */
  public NotebookSource retry(UUID courseCohortId, CallerIdentity student, UUID sourceId) {
    NotebookSource source = find(courseCohortId, student, sourceId);
    NotebookFailure failure = source.failure();
    if (source.state() != NotebookSourceState.FAILED || failure == null || !failure.retryable()
        || !sources.requeue(sourceId, courseCohortId, student.delegatedUserId())) {
      throw new CodedException(CatalogCodes.LLM_NOTEBOOK_SOURCE_NOT_RETRYABLE,
          "La fuente no se puede reintentar", Map.of("sourceId", sourceId.toString()));
    }
    return find(courseCohortId, student, sourceId);
  }

  /** @param courseCohortId curso
   * @param student alumno autenticado
   * @param sourceId fuente, que se borra con todo lo leído de ella */
  public void delete(UUID courseCohortId, CallerIdentity student, UUID sourceId) {
    if (!sources.delete(sourceId, courseCohortId, student.delegatedUserId())) {
      throw notFound(sourceId);
    }
  }

  /** @param courseCohortId curso archivado
   * @return cuántas fuentes propias se borraron, de todos sus alumnos */
  public int deleteCohort(UUID courseCohortId) {
    return sources.deleteByCohort(courseCohortId);
  }

  private NotebookSource find(UUID courseCohortId, CallerIdentity student, UUID sourceId) {
    return sources.find(sourceId, courseCohortId, student.delegatedUserId())
        .orElseThrow(() -> notFound(sourceId));
  }

  private NotebookSource add(UUID courseCohortId, CallerIdentity student, NotebookSourceKind kind,
      String name, String url, Content content) {
    // Hash y validación ya hechos: la transacción no espera al archivo.
    return transactions.execute(status -> addLocked(courseCohortId, student, kind, name, url, content));
  }

  private NotebookSource addLocked(UUID courseCohortId, CallerIdentity student, NotebookSourceKind kind,
      String name, String url, Content content) {
    UUID learner = student.delegatedUserId();
    // Con el lock, dos altas a la vez no pasan juntas el tope ni el duplicado.
    sources.lockOwner(courseCohortId, learner);
    var existing = sources.findByHash(courseCohortId, learner, content.hash());
    if (existing.isPresent()) {
      return existing.get();
    }
    files.requireRoom(courseCohortId, learner, kind);
    if (sources.count(courseCohortId, learner) >= settings.maxOwnSources()) {
      throw new CodedException(CatalogCodes.LLM_NOTEBOOK_SOURCE_LIMIT_REACHED,
          "Ya tenés el máximo de fuentes propias", Map.of("maxOwnSources", settings.maxOwnSources()));
    }
    // Bajo el lock no hay carrera con otro alta igual: un duplicado acá es un
    // error real y no se puede consultar nada más en la transacción abortada.
    return sources.insert(new NewSource(courseCohortId, learner, kind, name, url, content,
        new Trace(student.requestId(), student.traceparent())));
  }

  private URI publicUri(String url) {
    try {
      return publicUrls.apply(url == null ? "" : url.strip());
    } catch (RuntimeException invalid) {
      throw new CodedException(CatalogCodes.LLM_NOTEBOOK_UNSUPPORTED_SOURCE,
          "La dirección no es válida o no es pública", invalid);
    }
  }

  private static CodedException unsupported(String detail) {
    return new CodedException(CatalogCodes.LLM_NOTEBOOK_UNSUPPORTED_SOURCE, detail);
  }

  private static CodedException notFound(UUID sourceId) {
    return new CodedException(CatalogCodes.LLM_NOTEBOOK_SOURCE_NOT_FOUND, "Fuente no encontrada",
        Map.of("sourceId", sourceId.toString()));
  }

  private static String sha256(byte[] content) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException("SHA-256 requerido por Java", impossible);
    }
  }
}
