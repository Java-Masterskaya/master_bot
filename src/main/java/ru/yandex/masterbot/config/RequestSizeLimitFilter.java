package ru.yandex.masterbot.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public class RequestSizeLimitFilter extends OncePerRequestFilter {
  private final ObjectMapper objectMapper;
  private final long maxBytes;

  public RequestSizeLimitFilter(
      ObjectMapper objectMapper, @Value("${app.intake.max-body-bytes:65536}") long maxBytes) {
    this.objectMapper = objectMapper;
    this.maxBytes = maxBytes;
  }

  @Override
  protected boolean shouldNotFilter(HttpServletRequest request) {
    return !request.getRequestURI().startsWith("/api/v1/intake/");
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {

    long contentLength = request.getContentLengthLong();
    if (contentLength > maxBytes) {
      writePayloadTooLarge(response);
      return;
    }

    if (contentLength < 0) {
      chain.doFilter(new LimitedRequestWrapper(request, maxBytes), response);
    } else {
      chain.doFilter(request, response);
    }
  }

  private void writePayloadTooLarge(HttpServletResponse response) throws IOException {
    response.setStatus(HttpStatus.PAYLOAD_TOO_LARGE.value());
    response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
    ProblemDetail problem =
        ProblemDetail.forStatusAndDetail(
            HttpStatus.PAYLOAD_TOO_LARGE, "Тело запроса превышает " + maxBytes + " байт");
    problem.setTitle("Payload too large");
    objectMapper.writeValue(response.getOutputStream(), problem);
  }
}
