package ru.yandex.masterbot.config;

import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

/** Выбирает polling тем же способом привязки режима, что и AppProperties. */
public class TelegramPollingCondition implements Condition {
  @Override
  public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
    return Binder.get(context.getEnvironment())
        .bind("app.channels.telegram", AppProperties.Channel.class)
        .map(channel -> channel.mode() == AppProperties.Mode.POLLING)
        .orElse(false);
  }
}
