package ru.yandex.masterbot.application.application;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.masterbot.domain.Application;
import ru.yandex.masterbot.domain.ApplicationStatus;
import ru.yandex.masterbot.domain.brief.Brief;
import ru.yandex.masterbot.domain.requester.Requester;
import ru.yandex.masterbot.port.ApplicationDetailsQuery;

/**
 * Сервис прикладного уровня для управления жизненным циклом заявок.
 *
 * <p>Отвечает за создание заявок, получение их по идентификатору и изменение статуса. После
 * создания заявки и изменения её статуса публикует соответствующие события для дальнейшей
 * обработки.
 */
@Service
public class ApplicationService {

  /** Хранилище для создания, поиска и изменения заявок. */
  private final ApplicationStore applicationStore;

  /** Порт для получения расширенной информации о заявке. */
  private final ApplicationDetailsQuery detailsQuery;

  /** Публикатор событий приложения. */
  private final ApplicationEventPublisher events;

  public ApplicationService(
      ApplicationStore applicationStore,
      ApplicationDetailsQuery detailsQuery,
      ApplicationEventPublisher events) {
    this.applicationStore = applicationStore;
    this.detailsQuery = detailsQuery;
    this.events = events;
  }

  /**
   * Создаёт новую заявку.
   *
   * <p>После сохранения публикует событие {@link ApplicationCreated}, которое сообщает остальным
   * компонентам приложения о появлении заявки.
   *
   * @param brief краткое описание заявки
   * @param source источник поступления заявки
   * @param requester данные пользователя, отправившего заявку
   * @return созданная заявка
   */
  @Transactional
  public Application create(Brief brief, String source, Requester requester) {
    // Сохраняем заявку и получаем её с присвоенными идентификатором и номером.
    Application application = applicationStore.create(brief, source, requester);

    // Публикуем событие о создании заявки для асинхронной обработки другими компонентами.
    events.publishEvent(
        new ApplicationCreated(application.id(), application.number(), source, brief, requester));

    return application;
  }

  /**
   * Создаёт новую заявку с сохранением исходного содержимого запроса.
   *
   * <p>Исходный payload сохраняется отдельно от структурированных данных заявки, чтобы при
   * необходимости можно было обратиться к первоначальному сообщению.
   *
   * @param brief краткое описание заявки
   * @param source источник поступления заявки
   * @param requester данные пользователя, отправившего заявку
   * @param rawPayload исходные данные запроса в формате ключ-значение
   * @return созданная заявка
   */
  @Transactional
  public Application create(
      Brief brief, String source, Requester requester, Map<String, Object> rawPayload) {
    // Сохраняем заявку вместе с исходным payload.
    Application application = applicationStore.create(brief, source, requester, rawPayload);

    // Уведомляем приложение о создании заявки.
    events.publishEvent(
        new ApplicationCreated(application.id(), application.number(), source, brief, requester));

    return application;
  }

  /**
   * Находит заявку по идентификатору.
   *
   * @param id идентификатор заявки
   * @return Optional с заявкой, если она найдена
   */
  public Optional<Application> findById(UUID id) {
    return applicationStore.findById(id);
  }

  /**
   * Изменяет статус заявки.
   *
   * <p>Перед изменением получает текущие данные заявки, чтобы сохранить информацию о предыдущем
   * состоянии и передать её в событии.
   *
   * <p>Событие {@link StatusChanged} публикуется только в том случае, если после выполнения
   * операции статус действительно изменился.
   *
   * @param id идентификатор заявки
   * @param target новый статус
   * @param actor пользователь или система, инициировавшие изменение
   * @param comment комментарий к изменению статуса
   * @return заявка с обновлённым статусом
   */
  @Transactional
  public Application transition(UUID id, ApplicationStatus target, String actor, String comment) {
    // Получаем данные заявки до изменения, чтобы сохранить информацию о предыдущем состоянии.
    Optional<ApplicationDetailsQuery.Details> details = detailsQuery.findDetails(id);

    // Выполняем изменение статуса через хранилище.
    Application application = applicationStore.transition(id, target, actor, comment);

    // Для публикации события необходимы данные заявки, полученные до изменения.
    ApplicationDetailsQuery.Details before =
        details.orElseThrow(() -> new IllegalStateException("Application details missing"));

    // Не публикуем событие, если статус фактически не изменился.
    if (before.status() != application.status()) {
      events.publishEvent(
          new StatusChanged(
              id,
              application.number(),
              application.status(),
              comment,
              application.version(),
              before.requester()));
    }

    return application;
  }
}
