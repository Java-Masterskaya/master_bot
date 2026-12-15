package ru.yandex.masterbot.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.Refill;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public class RateLimitFilter extends OncePerRequestFilter {
  private final Map<String, Bucket> buckets = new ConcurrentHashMap<>();
  private final ObjectMapper objectMapper;
  private final int rps;
  private final int burst;

  public RateLimitFilter(
      ObjectMapper objectMapper,
      @Value("${app.intake.rate-limit.rps:10}") int rps,
      @Value("${app.intake.rate-limit.burst:20}") int burst) {
    this.objectMapper = objectMapper;
    this.rps = rps;
    this.burst = burst;
  }

  @Override
  protected boolean shouldNotFilter(HttpServletRequest request) {
    return !request.getRequestURI().startsWith("/api/v1/intake/");
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
    if (authentication == null
        || !authentication.isAuthenticated()
        || authentication.getAuthorities().stream()
            .noneMatch(a -> "ROLE_INTAKE".equals(a.getAuthority()))) {
      chain.doFilter(request, response);
      return;
    }

    String token = extractBearer(request);
    if (token == null) {
      chain.doFilter(request, response);
      return;
    }

    Bucket bucket =
        buckets.computeIfAbsent(
            token,
            t ->
                Bucket.builder()
                    .addLimit(Bandwidth.classic(burst, Refill.greedy(rps, Duration.ofSeconds(1))))
                    .build());

    if (bucket.tryConsume(1)) {
      chain.doFilter(request, response);
    } else {
      response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
      response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
      response.setHeader("Retry-After", "1");
      ProblemDetail problem =
          ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS, "Превышен лимит запросов");
      problem.setTitle("Too many requests");
      objectMapper.writeValue(response.getOutputStream(), problem);
    }
  }

  private String extractBearer(HttpServletRequest request) {
    String header = request.getHeader("Authorization");
    return header != null && header.startsWith("Bearer ") ? header.substring(7) : null;
  }
}
