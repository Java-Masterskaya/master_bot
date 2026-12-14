package ru.yandex.masterbot.adapter.telegram.webhook;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Conditional;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import ru.yandex.masterbot.adapter.telegram.client.dto.TelegramUpdate;
import ru.yandex.masterbot.adapter.telegram.inbound.TelegramUpdateProcessor;
import ru.yandex.masterbot.application.channel.IncomingEventProcessor;
import ru.yandex.masterbot.config.TelegramWebhookCondition;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.domain.channel.IncomingEvent;
import ru.yandex.masterbot.port.ChannelLock;

/** Подтверждает update только после завершения бизнес-транзакции. */
@Slf4j
@RestController
@Conditional(TelegramWebhookCondition.class)
@RequestMapping(TelegramWebhookController.PATH)
public class TelegramWebhookController {
  public static final String PATH = "/api/v1/telegram/webhook";
  private final ReentrantLock localLock = new ReentrantLock();
  private final ChannelLock channelLock;
  private final TelegramDeliveryLifecycle delivery;
  private final TelegramUpdateProcessor updates;
  private final IncomingEventProcessor events;
  private final ObjectMapper mapper;

  public TelegramWebhookController(
      ChannelLock channelLock,
      TelegramDeliveryLifecycle delivery,
      TelegramUpdateProcessor updates,
      IncomingEventProcessor events,
      ObjectMapper mapper) {
    this.channelLock = channelLock;
    this.delivery = delivery;
    this.updates = updates;
    this.events = events;
    this.mapper = mapper;
  }

  @PostMapping
  public ResponseEntity<Void> receive(@RequestBody JsonNode body) {
    JsonNode updateId = body.path("update_id");
    if (!body.isObject()
        || !updateId.isIntegralNumber()
        || !updateId.canConvertToLong()
        || updateId.longValue() < 0) {
      return ResponseEntity.badRequest().build();
    }

    TelegramUpdate update;
    try {
      update = mapper.treeToValue(body, TelegramUpdate.class);
    } catch (com.fasterxml.jackson.core.JsonProcessingException exception) {
      return ResponseEntity.badRequest().build();
    }

    if (!delivery.isReady() || !localLock.tryLock()) {
      return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
    }

    boolean acquired = false;
    try {
      acquired = channelLock.tryAcquire(Channel.TELEGRAM);
      if (!acquired) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
      }
      Optional<IncomingEvent> event = updates.process(update);
      if (!channelLock.isHeld(Channel.TELEGRAM)) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
      }
      // Внешней транзакции нет: process возвращается после commit или rollback.
      if (event.isEmpty()
          || events.process(event.get()) == IncomingEventProcessor.Outcome.PROCESSED) {
        return ResponseEntity.ok().build();
      }
      return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
    } catch (RuntimeException exception) {
      log.error("Не удалось обработать webhook Telegram");
      return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
    } finally {
      try {
        if (acquired) {
          channelLock.release(Channel.TELEGRAM);
        }
      } catch (RuntimeException exception) {
        log.error("Не удалось освободить блокировку webhook Telegram");
      } finally {
        localLock.unlock();
      }
    }
  }
}
