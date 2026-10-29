package ar.edu.utn.frc.tup.piv.llm.configuration;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

/**
 * Request wrapper that keeps a private copy of the JSON body so the course gate
 * can inspect it and the controller can read it again unchanged.
 */
final class CachedBodyRequest extends HttpServletRequestWrapper {

  /** Body bytes read from the original request. */
  private final byte[] body;

  /**
   * @param request original request
   * @param maxBytes top of the body this wrapper is willing to keep
   * @throws BodyTooLargeException when the body exceeds {@code maxBytes}
   * @throws IOException when the original body cannot be read
   */
  CachedBodyRequest(HttpServletRequest request, int maxBytes) throws IOException {
    super(request);
    byte[] read = request.getInputStream().readNBytes(maxBytes + 1);
    if (read.length > maxBytes) {
      throw new BodyTooLargeException();
    }
    this.body = read;
  }

  /** @return a copy of the buffered body, for the course gate */
  byte[] cachedBody() {
    return body.clone();
  }

  @Override
  public ServletInputStream getInputStream() {
    ByteArrayInputStream source = new ByteArrayInputStream(body);
    return new ServletInputStream() {
      @Override
      public int read() {
        return source.read();
      }

      @Override
      public int read(byte[] target, int offset, int length) {
        return source.read(target, offset, length);
      }

      @Override
      public boolean isFinished() {
        return source.available() == 0;
      }

      @Override
      public boolean isReady() {
        return true;
      }

      @Override
      public void setReadListener(ReadListener listener) {
        throw new UnsupportedOperationException("Synchronous body only");
      }
    };
  }

  @Override
  public BufferedReader getReader() {
    Charset charset = getCharacterEncoding() == null
        ? StandardCharsets.UTF_8
        : Charset.forName(getCharacterEncoding());
    return new BufferedReader(new InputStreamReader(getInputStream(), charset));
  }

  @Override
  public int getContentLength() {
    return body.length;
  }

  @Override
  public long getContentLengthLong() {
    return body.length;
  }

  /** Raised when the body is larger than the gate is willing to buffer. */
  static final class BodyTooLargeException extends IOException {
    private static final long serialVersionUID = 1L;

    BodyTooLargeException() {
      super("Request body exceeds the gate limit");
    }
  }
}
