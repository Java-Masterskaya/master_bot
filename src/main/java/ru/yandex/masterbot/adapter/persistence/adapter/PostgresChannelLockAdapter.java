package ru.yandex.masterbot.adapter.persistence.adapter;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.EnumMap;
import java.util.Map;
import javax.sql.DataSource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Repository;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.port.ChannelLock;

/**
 * Реализация распределённой блокировки каналов через PostgreSQL session-level advisory locks.
 *
 * <p>Соединение удерживается открытым до освобождения блокировки.
 */
@Slf4j
@Repository
public class PostgresChannelLockAdapter implements ChannelLock {

  /**
   * Пространство имён блокировок приложения. Должно быть одинаковым на всех экземплярах приложения.
   */
  private static final int LOCK_NAMESPACE = 0x4D42544F;

  private static final String ACQUIRE_SQL = "SELECT pg_try_advisory_lock(?, ?)";

  private static final String RELEASE_SQL = "SELECT pg_advisory_unlock(?, ?)";

  private final DataSource dataSource;

  /** Соединения, удерживающие блокировки. Для каждого канала хранится отдельная DB-сессия. */
  private final Map<Channel, Connection> connections = new EnumMap<>(Channel.class);

  public PostgresChannelLockAdapter(DataSource dataSource) {
    this.dataSource = dataSource;
  }

  @Override
  public synchronized boolean tryAcquire(Channel channel) {
    if (connections.containsKey(channel)) {
      return true;
    }

    Connection connection = null;

    try {
      connection = dataSource.getConnection();
      connection.setAutoCommit(true);

      int lockId = lockId(channel);

      try (PreparedStatement statement = connection.prepareStatement(ACQUIRE_SQL)) {

        statement.setInt(1, LOCK_NAMESPACE);
        statement.setInt(2, lockId);

        try (ResultSet resultSet = statement.executeQuery()) {
          if (!resultSet.next() || !resultSet.getBoolean(1)) {
            log.debug("Блокировка канала {} уже занята другим экземпляром", channel);

            connection.close();
            return false;
          }
        }
      }

      connections.put(channel, connection);

      log.info("Получена polling-блокировка канала {}", channel);
      return true;

    } catch (SQLException exception) {
      closeQuietly(connection);

      throw new IllegalStateException(
          "Не удалось получить блокировку канала " + channel, exception);
    }
  }

  @Override
  public synchronized void release(Channel channel) {
    Connection connection = connections.remove(channel);

    if (connection == null) {
      return;
    }

    try (PreparedStatement statement = connection.prepareStatement(RELEASE_SQL)) {

      statement.setInt(1, LOCK_NAMESPACE);
      statement.setInt(2, lockId(channel));

      try (ResultSet resultSet = statement.executeQuery()) {
        if (resultSet.next() && resultSet.getBoolean(1)) {
          log.info("Освобождена polling-блокировка канала {}", channel);
        } else {
          log.warn("PostgreSQL не подтвердил освобождение блокировки канала {}", channel);
        }
      }

    } catch (SQLException exception) {
      log.error("Ошибка освобождения блокировки канала {}", channel, exception);

      /*
       * Если unlock завершился ошибкой, соединение нельзя
       * просто вернуть в пул: session-level lock может остаться.
       * Принудительно прерываем соединение.
       */
      abortQuietly(connection);
      return;
    }

    closeQuietly(connection);
  }

  /**
   * Стабильные идентификаторы каналов.
   *
   * <p>Не используй ordinal(): порядок enum может измениться.
   */
  private int lockId(Channel channel) {
    return switch (channel) {
      case TELEGRAM -> 1;
      case YANDEX360 -> 2;
    };
  }

  private void closeQuietly(Connection connection) {
    if (connection == null) {
      return;
    }

    try {
      connection.close();
    } catch (SQLException exception) {
      log.warn("Не удалось закрыть соединение блокировки", exception);
      abortQuietly(connection);
    }
  }

  private void abortQuietly(Connection connection) {
    try {
      connection.abort(Runnable::run);
    } catch (SQLException exception) {
      log.warn("Не удалось принудительно закрыть соединение", exception);
    }
  }
}
