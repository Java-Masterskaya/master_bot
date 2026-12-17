package ru.yandex.masterbot.adapter.telegram.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import ru.yandex.masterbot.adapter.telegram.inbound.TelegramUpdateProcessor;
import ru.yandex.masterbot.application.channel.IncomingEventProcessor;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.domain.channel.ChannelUserRef;
import ru.yandex.masterbot.domain.channel.IncomingEvent;
import ru.yandex.masterbot.port.ChannelLock;

class TelegramWebhookControllerTest {
  private final ObjectMapper mapper = new ObjectMapper();
  private final ChannelLock lock = mock(ChannelLock.class);
  private final TelegramDeliveryLifecycle delivery = mock(TelegramDeliveryLifecycle.class);
  private final TelegramUpdateProcessor updates = mock(TelegramUpdateProcessor.class);
  private final IncomingEventProcessor events = mock(IncomingEventProcessor.class);
  private final IncomingEvent event =
      new IncomingEvent.Text(
          Channel.TELEGRAM, "1", new ChannelUserRef(Channel.TELEGRAM, "1", "1", "Тест"), "Привет");
  private TelegramWebhookController controller;

  @BeforeEach
  void setUp() {
    controller = new TelegramWebhookController(lock, delivery, updates, events, mapper);
    when(delivery.isReady()).thenReturn(true);
    when(lock.tryAcquire(Channel.TELEGRAM)).thenReturn(true);
    when(lock.isHeld(Channel.TELEGRAM)).thenReturn(true);
    when(updates.process(any())).thenReturn(Optional.of(event));
  }

  @ParameterizedTest
  @EnumSource(IncomingEventProcessor.Outcome.class)
  void mapsOutcomeAndReleasesLock(IncomingEventProcessor.Outcome outcome) throws Exception {
    when(events.process(event)).thenReturn(outcome);
    assertThat(controller.receive(mapper.readTree("{\"update_id\":1}")).getStatusCode().value())
        .isEqualTo(outcome == IncomingEventProcessor.Outcome.PROCESSED ? 200 : 503);
    org.mockito.InOrder order = inOrder(lock, events);
    order.verify(lock).tryAcquire(Channel.TELEGRAM);
    order.verify(lock).isHeld(Channel.TELEGRAM);
    order.verify(events).process(event);
    order.verify(lock).release(Channel.TELEGRAM);
  }

  @Test
  void releasesBothLocksAfterMappingFailure() throws Exception {
    when(updates.process(any()))
        .thenThrow(new IllegalStateException())
        .thenReturn(Optional.empty());
    assertThat(controller.receive(mapper.readTree("{\"update_id\":1}")).getStatusCode().value())
        .isEqualTo(503);
    assertThat(receiveFromAnotherThread()).isEqualTo(200);
    assertThat(receiveFromAnotherThread()).isEqualTo(200);
    verify(lock, times(3)).release(Channel.TELEGRAM);
  }

  @Test
  void releasesLocalLockEvenIfReleaseFails() throws Exception {
    when(updates.process(any())).thenReturn(Optional.empty());
    doThrow(new IllegalStateException()).when(lock).release(Channel.TELEGRAM);
    assertThat(receiveFromAnotherThread()).isEqualTo(200);
    assertThat(receiveFromAnotherThread()).isEqualTo(200);
  }

  @Test
  void releasesLocalLockAfterAcquireAndBusinessExceptions() throws Exception {
    when(lock.tryAcquire(Channel.TELEGRAM)).thenThrow(new IllegalStateException()).thenReturn(true);
    assertThat(controller.receive(mapper.readTree("{\"update_id\":1}")).getStatusCode().value())
        .isEqualTo(503);
    when(events.process(event)).thenThrow(new IllegalStateException());
    assertThat(receiveFromAnotherThread()).isEqualTo(503);
    doReturn(IncomingEventProcessor.Outcome.PROCESSED).when(events).process(event);
    assertThat(receiveFromAnotherThread()).isEqualTo(200);
    verify(lock, times(2)).release(Channel.TELEGRAM);
  }

  private int receiveFromAnotherThread() throws Exception {
    try (java.util.concurrent.ExecutorService executor = Executors.newSingleThreadExecutor()) {
      return executor
          .submit(() ->
              controller.receive(mapper.readTree("{\"update_id\":1}")).getStatusCode().value())
          .get(5, TimeUnit.SECONDS);
    }
  }

  @Test
  void rejectsUnavailableDeliveryAndBusyDistributedLock() throws Exception {
    when(delivery.isReady()).thenReturn(false);
    assertThat(controller.receive(mapper.readTree("{\"update_id\":1}")).getStatusCode().value())
        .isEqualTo(503);
    verifyNoInteractions(lock);
    when(delivery.isReady()).thenReturn(true);
    when(lock.tryAcquire(Channel.TELEGRAM)).thenReturn(false);
    assertThat(controller.receive(mapper.readTree("{\"update_id\":1}")).getStatusCode().value())
        .isEqualTo(503);
    verify(lock, never()).release(any());
  }

  @Test
  void retriesNullOutcomeAndLockLoss() throws Exception {
    assertThat(controller.receive(mapper.readTree("{\"update_id\":1}")).getStatusCode().value())
        .isEqualTo(503);
    when(lock.isHeld(Channel.TELEGRAM)).thenReturn(false);
    assertThat(controller.receive(mapper.readTree("{\"update_id\":1}")).getStatusCode().value())
        .isEqualTo(503);
    verify(events).process(event);
  }

  @Test
  void rejectsConcurrentRequestsOnSameInstance() throws Exception {
    CountDownLatch entered = new CountDownLatch(1);
    CountDownLatch finish = new CountDownLatch(1);
    when(updates.process(any()))
        .thenAnswer(invocation -> {
          entered.countDown();
          assertThat(finish.await(5, TimeUnit.SECONDS)).isTrue();
          return Optional.empty();
        });
    try (java.util.concurrent.ExecutorService executor = Executors.newSingleThreadExecutor()) {
      java.util.concurrent.Future<Integer> first =
          executor.submit(() ->
              controller.receive(mapper.readTree("{\"update_id\":1}")).getStatusCode().value());
      try {
        assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(controller.receive(mapper.readTree("{\"update_id\":2}")).getStatusCode().value())
            .isEqualTo(503);
      } finally {
        finish.countDown();
      }
      assertThat(first.get(5, TimeUnit.SECONDS)).isEqualTo(200);
    }
    verify(lock).tryAcquire(Channel.TELEGRAM);
  }
}
