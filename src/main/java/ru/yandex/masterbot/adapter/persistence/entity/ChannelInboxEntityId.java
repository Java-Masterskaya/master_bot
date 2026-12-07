package ru.yandex.masterbot.adapter.persistence.entity;

import java.io.Serializable;
import java.util.Objects;

public class ChannelInboxEntityId implements Serializable {
  private String channel;
  private String updateId;

  protected ChannelInboxEntityId() {}

  public ChannelInboxEntityId(String channel, String updateId) {
    this.channel = channel;
    this.updateId = updateId;
  }

  public String getChannel() {
    return channel;
  }

  public String getUpdateId() {
    return updateId;
  }

  @Override
  public boolean equals(Object o) {
    if (this == o) {
      return true;
    }
    if (o == null || getClass() != o.getClass()) {
      return false;
    }
    ChannelInboxEntityId that = (ChannelInboxEntityId) o;
    return Objects.equals(channel, that.channel) && Objects.equals(updateId, that.updateId);
  }

  @Override
  public int hashCode() {
    return Objects.hash(channel, updateId);
  }
}
