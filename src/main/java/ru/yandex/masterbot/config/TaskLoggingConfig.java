package ru.yandex.masterbot.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.TaskDecorator;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/** Добавляет correlation ID задачам стандартных исполнителя и планировщика Spring. */
@Configuration
public class TaskLoggingConfig {

  /** Доставка сообщений может долго ждать сеть и не должна задерживать остальные задачи. */
  private static final int SCHEDULER_THREADS = 5;

  @Bean
  public TaskDecorator correlationTaskDecorator() {
    return CorrelationId::decorate;
  }

  @Bean
  public ThreadPoolTaskScheduler taskScheduler(TaskDecorator correlationTaskDecorator) {
    ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
    scheduler.setPoolSize(SCHEDULER_THREADS);
    scheduler.setTaskDecorator(correlationTaskDecorator);
    return scheduler;
  }
}
