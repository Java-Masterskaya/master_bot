package ru.yandex.masterbot.application.dialog;

import org.jspecify.annotations.NonNull;
import org.springframework.stereotype.Service;
import ru.yandex.masterbot.domain.channel.IncomingEvent;

@Service
public class DialogServiceStub implements DialogService {

  @Override
  public void onEvent(@NonNull IncomingEvent event) {
    // Временная заглушка.
    // Реальная обработка будет добавлена позднее.
  }
}
