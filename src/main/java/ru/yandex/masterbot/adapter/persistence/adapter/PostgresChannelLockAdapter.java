package ru.yandex.masterbot.adapter.persistence.adapter;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import javax.sql.DataSource;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.springframework.stereotype.Repository;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.port.ChannelLock;

/**
 * Реализация распределённой блокировки каналов через PostgreSQL session-level advisory locks.
 *
 * <p>Advisory lock позволяет нескольким экземплярам приложения координировать доступ к одному
 * каналу. Одновременно только один экземпляр может получить блокировку конкретного канала и
 * выполнять его polling.
 *
 * <p>Блокировка привязана к PostgreSQL-сессии, поэтому соединение удерживается открытым до
 * освобождения блокировки. Для каждого канала используется отдельное соединение.
 */
@Slf4j
@Repository
public class PostgresChannelLockAdapter implements ChannelLock {

  /**
   * Пространство имён блокировок приложения.
   *
   * <p>Должно быть одинаковым на всех экземплярах приложения, чтобы они конкурировали за одни и те
   * же блокировки. Отдельное пространство имён позволяет не пересекаться с advisory locks других
   * приложений, использующих ту же базу данных.
   */
  private static final int LOCK_NAMESPACE = 0x4D42544F;

  /** SQL-запрос для неблокирующей попытки получить advisory lock. */
  private static final String ACQUIRE_SQL = "SELECT pg_try_advisory_lock(?, ?)";

  /** SQL-запрос для освобождения ранее полученной advisory lock. */
  private static final String RELEASE_SQL = "SELECT pg_advisory_unlock(?, ?)";

  /**
   * Проверяет, удерживает ли текущая PostgreSQL-сессия нужную advisory lock.
   *
   * <p>Для двух целочисленных ключей PostgreSQL использует: classid — первый ключ, objid — второй
   * ключ, objsubid = 2.
   */
  private static final String CHECK_LOCK_SQL =
      """
      SELECT EXISTS (
          SELECT 1
          FROM pg_locks
          WHERE locktype = 'advisory'
            AND pid = pg_backend_pid()
            AND classid = ?::oid
            AND objid = ?::oid
            AND objsubid = 2
            AND granted
      )
      """;

  private final DataSource dataSource;

  /**
   * Соединения, удерживающие блокировки.
   *
   * <p>Для каждого канала хранится отдельная DB-сессия, поскольку PostgreSQL освобождает
   * session-level advisory lock только при явном unlock или завершении соответствующей сессии.
   */
  private final Map<Channel, Connection> connections = new EnumMap<>(Channel.class);

  public PostgresChannelLockAdapter(DataSource dataSource) {
    this.dataSource = Objects.requireNonNull(dataSource);
  }

  /**
   * Пытается получить распределённую блокировку указанного канала.
   *
   * <p>Если текущий экземпляр уже удерживает действующее соединение с блокировкой, повторный
   * SQL-запрос не выполняется.
   *
   * <p>Если блокировка занята другим экземпляром, метод возвращает false. При успешном получении
   * соединение сохраняется и удерживается до вызова release().
   *
   * @param channel канал, для которого запрашивается блокировка
   * @return true, если блокировка получена или уже удерживается текущим экземпляром; false, если
   *     блокировка занята другим экземпляром
   */
  @Override
  public synchronized boolean tryAcquire(@NonNull Channel channel) {
    Objects.requireNonNull(channel, "channel не должен быть null");

    // Проверяем, не удерживает ли текущий экземпляр блокировку этого канала.
    Connection existing = connections.get(channel);

    if (existing != null) {
      // Проверяем доступность соединения и фактическое владение advisory lock.
      if (isConnectionValid(existing, channel)) {
        return true;
      }

      // Соединение потеряно или больше не удерживает нужную блокировку.
      // Удаляем устаревшую ссылку, чтобы не считать блокировку полученной.
      //noinspection resource
      connections.remove(channel);

      // Принудительно закрываем старую DB-сессию.
      // Это исключает возврат потенциально удерживающего lock соединения в пул.
      abortQuietly(existing);
    }

    Connection connection = null;

    try {
      // Получаем отдельное соединение, которое будет удерживаться всё время
      // владения advisory lock. Его нельзя возвращать в пул до освобождения блокировки.
      connection = dataSource.getConnection();

      // Session-level advisory lock не зависит от транзакции.
      // Включаем auto-commit, чтобы каждый SQL-запрос выполнялся самостоятельно.
      connection.setAutoCommit(true);

      // Пытаемся получить блокировку с уникальной парой namespace + channel ID.
      try (PreparedStatement statement = connection.prepareStatement(ACQUIRE_SQL)) {
        statement.setInt(1, LOCK_NAMESPACE);
        statement.setInt(2, lockId(channel));

        try (ResultSet resultSet = statement.executeQuery()) {

          // pg_try_advisory_lock возвращает false, если блокировка уже занята
          // другой PostgreSQL-сессией.
          if (!resultSet.next() || !resultSet.getBoolean(1)) {
            log.debug("Блокировка канала {} уже занята другим экземпляром", channel);

            // Блокировка не получена, поэтому соединение больше не требуется.
            closeQuietly(connection);
            return false;
          }
        }
      }

      // Сохраняем соединение, чтобы не потерять PostgreSQL-сессию,
      // которая удерживает advisory lock.
      connections.put(channel, connection);

      log.info("Получена polling-блокировка канала {}", channel);
      return true;

    } catch (SQLException exception) {
      // При ошибке нельзя точно знать, успел ли PostgreSQL получить lock.
      // Поэтому соединение нужно принудительно прервать, а не возвращать в пул.
      abortQuietly(connection);

      throw new IllegalStateException(
          "Не удалось получить блокировку канала " + channel, exception);
    }
  }

  /**
   * Проверяет, удерживает ли текущий экземпляр блокировку указанного канала.
   *
   * <p>Проверка выполняется через то же JDBC-соединение, на котором была получена advisory lock.
   * Наличие соединения в локальной карте само по себе не гарантирует, что PostgreSQL-сессия
   * продолжает удерживать блокировку.
   *
   * <p>Если соединение потеряно или проверка завершилась ошибкой, оно удаляется из локального
   * хранилища и принудительно закрывается.
   *
   * @param channel канал, блокировку которого необходимо проверить
   * @return true, если текущая PostgreSQL-сессия удерживает блокировку канала
   */
  @Override
  public synchronized boolean isHeld(@NonNull Channel channel) {
    Objects.requireNonNull(channel, "channel не должен быть null");

    Connection connection = connections.get(channel);

    if (connection == null) {
      return false;
    }

    if (isConnectionValid(connection, channel)) {
      return true;
    }

    // Не считаем блокировку удерживаемой, если проверка не подтвердила владение.
    //noinspection resource
    connections.remove(channel);

    // Соединение больше нельзя безопасно возвращать в пул:
    // его состояние относительно advisory lock неизвестно.
    abortQuietly(connection);

    log.warn("Экземпляр потерял advisory lock канала {}", channel);

    return false;
  }

  /**
   * Освобождает блокировку указанного канала.
   *
   * <p>Сначала извлекает удерживаемое соединение из локального хранилища, затем выполняет
   * pg_advisory_unlock на той же PostgreSQL-сессии.
   *
   * <p>Если освобождение завершается ошибкой или PostgreSQL не подтверждает освобождение
   * блокировки, соединение принудительно прерывается.
   *
   * @param channel канал, блокировку которого необходимо освободить
   */
  @Override
  public synchronized void release(@NonNull Channel channel) {
    Objects.requireNonNull(channel, "channel не должен быть null");

    // Удаляем соединение из локального хранилища.
    // Если соединения нет, текущий экземпляр не удерживает блокировку канала.
    Connection connection = connections.remove(channel);

    if (connection == null) {
      return;
    }

    // Освобождать advisory lock необходимо через ту же DB-сессию,
    // через которую она была получена.
    try (PreparedStatement statement = connection.prepareStatement(RELEASE_SQL)) {
      statement.setInt(1, LOCK_NAMESPACE);
      statement.setInt(2, lockId(channel));

      try (ResultSet resultSet = statement.executeQuery()) {

        // PostgreSQL возвращает true, если блокировка действительно освобождена.
        if (resultSet.next() && resultSet.getBoolean(1)) {
          log.info("Освобождена polling-блокировка канала {}", channel);
        } else {
          // false означает, что текущая сессия не освободила эту блокировку.
          // Не возвращаем соединение в пул, так как его состояние неизвестно.
          log.error(
              "PostgreSQL не подтвердил освобождение блокировки канала {}. "
                  + "Принудительно закрываем соединение.",
              channel);

          abortQuietly(connection);
          return;
        }
      }

    } catch (SQLException exception) {
      // Если соединение уже потеряно, ошибка unlock является ожидаемым следствием
      // завершения или разрыва PostgreSQL-сессии.
      if (isConnectionAvailable(connection)) {
        // Соединение доступно, но unlock завершился ошибкой.
        // Это действительно проблема освобождения блокировки.
        log.error("Ошибка освобождения блокировки канала {}", channel, exception);
      } else {
        // Соединение уже потеряно. PostgreSQL освободит session-level lock
        // при завершении соответствующей сессии.
        log.debug("Соединение канала {} уже потеряно при освобождении блокировки", channel);
      }

      // Не возвращаем соединение в пул, так как результат unlock неизвестен.
      abortQuietly(connection);
      return;
    }

    // После успешного unlock соединение больше не нужно.
    closeQuietly(connection);
  }

  /**
   * Проверяет доступность соединения и фактическое владение advisory lock.
   *
   * <p>Сначала проверяется доступность JDBC-соединения через isValid(). Затем через pg_locks
   * проверяется, что текущая PostgreSQL-сессия действительно удерживает блокировку указанного
   * канала.
   *
   * <p>Это важно, поскольку isValid() проверяет доступность соединения, но сама по себе не
   * гарантирует владение конкретной advisory lock.
   *
   * @param connection соединение, которое необходимо проверить
   * @param channel канал, для которого используется соединение
   * @return true, если соединение доступно и удерживает нужную блокировку
   */
  private boolean isConnectionValid(@NonNull Connection connection, Channel channel) {
    try {
      if (connection.isClosed() || !connection.isValid(2)) {
        return false;
      }

      // Проверяем наличие нужной блокировки именно в текущей PostgreSQL-сессии.
      try (PreparedStatement statement = connection.prepareStatement(CHECK_LOCK_SQL)) {
        statement.setInt(1, LOCK_NAMESPACE);
        statement.setInt(2, lockId(channel));

        try (ResultSet resultSet = statement.executeQuery()) {
          return resultSet.next() && resultSet.getBoolean(1);
        }
      }

    } catch (SQLException exception) {
      log.warn("Потеряно соединение или блокировка канала {}", channel, exception);
      return false;
    }
  }

  /**
   * Проверяет, доступно ли соединение после ошибки освобождения блокировки.
   *
   * <p>Используется только для выбора уровня логирования. Даже если соединение недоступно,
   * вызывается abortQuietly(), поскольку состояние серверной сессии может быть неизвестно.
   *
   * @param connection соединение, доступность которого необходимо проверить
   * @return true, если соединение доступно
   */
  private boolean isConnectionAvailable(Connection connection) {
    try {
      return !connection.isClosed() && connection.isValid(2);
    } catch (SQLException | RuntimeException exception) {
      return false;
    }
  }

  /**
   * Возвращает стабильный числовой идентификатор канала для advisory lock.
   *
   * <p>Идентификаторы должны совпадать на всех экземплярах приложения. Не используй ordinal():
   * порядок enum может измениться, что приведёт к несовпадению ключей блокировки между версиями
   * приложения.
   *
   * @param channel канал, для которого определяется идентификатор
   * @return стабильный идентификатор канала
   */
  private int lockId(@NonNull Channel channel) {
    return switch (channel) {
      case TELEGRAM -> 1;
      case YANDEX360 -> 2;
    };
  }

  /**
   * Пытается штатно закрыть соединение.
   *
   * <p>Если используется пул соединений, close() обычно возвращает соединение в пул. Поэтому этот
   * метод применяется только тогда, когда блокировка не была получена либо уже успешно освобождена.
   *
   * @param connection соединение, которое необходимо закрыть
   */
  private void closeQuietly(Connection connection) {
    if (connection == null) {
      return;
    }

    try {
      connection.close();
    } catch (SQLException exception) {
      log.warn("Не удалось закрыть соединение блокировки", exception);

      // Если штатное закрытие не удалось, пытаемся принудительно завершить сессию.
      abortQuietly(connection);
    }
  }

  /**
   * Пытается принудительно прервать JDBC-соединение.
   *
   * <p>Используется, когда результат операции с advisory lock неизвестен или штатное освобождение
   * блокировки завершилось ошибкой.
   *
   * <p>Завершение PostgreSQL-сессии автоматически освобождает все session-level advisory locks,
   * удерживаемые этой сессией.
   *
   * @param connection соединение, которое необходимо прервать
   */
  private void abortQuietly(Connection connection) {
    if (connection == null) {
      return;
    }

    try {
      // Runnable::run выполняет abort непосредственно в текущем потоке.
      connection.abort(Runnable::run);
    } catch (SQLException | RuntimeException exception) {
      log.error(
          "КРИТИЧЕСКАЯ ОШИБКА: не удалось принудительно закрыть соединение. "
              + "Блокировка PostgreSQL может остаться занятой.",
          exception);
    }
  }
}
