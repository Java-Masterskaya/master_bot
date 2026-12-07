package ru.yandex.masterbot.adapter.persistence.entity;

import java.io.Serializable;
import java.util.Objects;

public class DialogStateEntityId implements Serializable {
  private String channel;
  private String userId;

  protected DialogStateEntityId() {}

  public DialogStateEntityId(String channel, String userId) {
    this.channel = channel;
    this.userId = userId;
  }

  public String getChannel() {
    return channel;
  }

  public String getUserId() {
    return userId;
  }

  @Override
  public boolean equals(Object o) {
    if (this == o) {
      return true;
    }
    if (o == null || getClass() != o.getClass()) {
      return false;
    }
    DialogStateEntityId that = (DialogStateEntityId) o;
    return Objects.equals(channel, that.channel) && Objects.equals(userId, that.userId);
  }

  @Override
  public int hashCode() {
    return Objects.hash(channel, userId);
  }
}
