package ru.yandex.masterbot.application.dialog;

import java.util.Optional;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.domain.dialog.DialogState;

public interface DialogStateStore {
  Optional<DialogState> find(Channel channel, String chatId);

  void save(DialogState state);
}
