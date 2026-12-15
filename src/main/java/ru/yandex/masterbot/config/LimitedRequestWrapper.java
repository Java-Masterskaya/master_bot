package ru.yandex.masterbot.config;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

class LimitedRequestWrapper extends HttpServletRequestWrapper {
  private final long maxBytes;

  LimitedRequestWrapper(HttpServletRequest request, long maxBytes) {
    super(request);
    this.maxBytes = maxBytes;
  }

  @Override
  public ServletInputStream getInputStream() throws IOException {
    ServletInputStream original = super.getInputStream();
    return new ServletInputStream() {
      private long read = 0;

      @Override
      public boolean isFinished() {
        return original.isFinished();
      }

      @Override
      public boolean isReady() {
        return original.isReady();
      }

      @Override
      public void setReadListener(ReadListener listener) {
        original.setReadListener(listener);
      }

      @Override
      public int read() throws IOException {
        int b = original.read();
        if (b != -1) {
          read++;
          if (read > maxBytes) {
            throw new PayloadTooLargeException(maxBytes);
          }
        }
        return b;
      }
    };
  }

  @Override
  public BufferedReader getReader() throws IOException {
    return new BufferedReader(new InputStreamReader(getInputStream(), StandardCharsets.UTF_8));
  }
}
