package ru.yandex.masterbot.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

public class LimitedRequestWrapperTest {
  @Test
  void readsBodyWithinLimit() throws Exception {
    byte[] body = "hello".getBytes(StandardCharsets.UTF_8);
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.setContent(body);

    LimitedRequestWrapper wrapper = new LimitedRequestWrapper(request, 10);

    assertThat(wrapper.getInputStream().readAllBytes()).isEqualTo(body);
  }

  @Test
  void throwsWhenBodyExceedsLimit() {
    byte[] body = new byte[20];
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.setContent(body);

    LimitedRequestWrapper wrapper = new LimitedRequestWrapper(request, 10);

    assertThatThrownBy(() -> wrapper.getInputStream().readAllBytes())
        .isInstanceOf(PayloadTooLargeException.class);
  }
}
