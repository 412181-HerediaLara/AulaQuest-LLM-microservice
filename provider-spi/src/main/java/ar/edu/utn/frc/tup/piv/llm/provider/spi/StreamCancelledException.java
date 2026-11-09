package ar.edu.utn.frc.tup.piv.llm.provider.spi;

/** The caller cancelled a stream; the HTTP call was aborted and no reply will follow. */
@SuppressWarnings("PMD.CommentSize")
public final class StreamCancelledException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** Creates the signal without a stack trace or provider data. */
  public StreamCancelledException() {
    super("The provider stream was cancelled", null, false, false);
  }
}
