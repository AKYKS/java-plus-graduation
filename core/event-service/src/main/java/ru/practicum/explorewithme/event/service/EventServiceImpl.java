package ru.practicum.explorewithme.event.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.practicum.explorewithme.category.dto.CategoryDto;
import ru.practicum.explorewithme.category.exception.CategoryNotFoundException;
import ru.practicum.explorewithme.category.mapper.CategoryMapper;
import ru.practicum.explorewithme.category.repository.CategoryRepository;
import ru.practicum.explorewithme.common.dto.*;
import ru.practicum.explorewithme.common.pagination.OffsetPageRequest;
import ru.practicum.explorewithme.event.dto.*;
import ru.practicum.explorewithme.event.entity.Event;
import ru.practicum.explorewithme.event.entity.LocationEmbeddable;
import ru.practicum.explorewithme.event.exception.*;
import ru.practicum.explorewithme.event.feign.EventRequestClient;
import ru.practicum.explorewithme.event.feign.EventUserClient;
import ru.practicum.explorewithme.event.feign.dto.EventUserDto;
import ru.practicum.explorewithme.event.mapper.EventMapper;
import ru.practicum.explorewithme.event.mapper.LocationMapper;
import ru.practicum.explorewithme.event.repository.EventRepository;
import ru.practicum.explorewithme.event.repository.specification.AdminEventSearchSpecification;
import ru.practicum.explorewithme.event.repository.specification.UsersEventSearchSpecifications;
import ru.practicum.explorewithme.stats.client.RecommendationsClient;
import ru.practicum.ewm.stats.proto.message.ActionTypeProto;
import ru.practicum.ewm.stats.proto.message.RecommendedEventProto;

import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
@Slf4j
public class EventServiceImpl implements EventService {
    @Value("${spring.application.name}")
    private String appName;
    private static final int ADMIN_MIN_OFFSET = 1;
    private static final int RECOMMENDATIONS_MAX = 20;

    private final EventRepository eventRepository;
    private final CategoryRepository categoryRepository;
    private final EventUserClient eventUserClient;
    private final EventRequestClient eventRequestClient;
    private final RecommendationsClient recommendationsClient;

    @Override
    public List<EventDto> getEvents(long userId, int from, int size) {
        log.debug("Инициировано получение событий пользователем с id {}", userId);
        Pageable pageable = new OffsetPageRequest(from, size);
        List<Event> result = eventRepository.findByInitiatorId(userId, pageable);
        log.debug("Получен список событий {}", result);
        return result.stream()
                .map(EventMapper::toEventDto)
                .toList();
    }

    @Override
    @Transactional
    public EventDto createEvent(long userId, NewEventDto newEventDto) {
        log.debug("Инициировано создание события {} пользователем с id {}", newEventDto, userId);
        EventExtra extraInfo = aggregateExtra(userId, newEventDto);
        Event event = EventMapper.toEvent(newEventDto);
        addExtra(event, extraInfo);
        setParamsOnCreation(event, newEventDto);
        Event saved = eventRepository.save(event);
        log.debug("Создано событие {}", saved);
        EventDto result = EventMapper.toEventDto(saved);
        addExtra(result, extraInfo);
        log.debug("Событие преобразовано в DTO {}", result);
        return result;
    }

    private EventExtra aggregateExtra(long userId, NewEventDto newEventDto) {
        EventExtra.EventExtraBuilder extraBuilder = EventExtra.builder();
        CategoryDto categoryInfo = categoryRepository.findById(newEventDto.getCategory())
                .map(CategoryMapper::toCategoryDto)
                .orElseThrow(() -> new CategoryNotFoundException(newEventDto.getCategory()));
        extraBuilder.category(categoryInfo);
        EventUserDto userInfo = eventUserClient.getUserById(userId);
        extraBuilder.initiator(userInfo);
        return extraBuilder.build();
    }

    private void addExtra(Event event, EventExtra extraInfo) {
        event.setCategoryId(extraInfo.getCategory().getId());
        event.setInitiatorId(extraInfo.getInitiator().getId());
    }

    private void addExtra(EventDto event, EventExtra extraInfo) {
        event.setCategory(extraInfo.getCategory());
        event.setInitiator(extraInfo.getInitiator());
    }

    private void setParamsOnCreation(Event event, NewEventDto newEventDto) {
        event.setCreatedOn(LocalDateTime.now());
        event.setStatus(EventStatus.PENDING);
        event.setRequestModeration(newEventDto.getRequestModerationOrDefault());
    }

    @Override
    public EventDto getEvent(long userId, long eventId) {
        log.debug("Инициировано получение события {} пользователем с id {}", eventId, userId);
        Event result = findEvent(eventId, userId);
        log.debug("Получено событие {}", result);
        return EventMapper.toEventDto(result);
    }

    private Event findEvent(long eventId, long userId) {
        return eventRepository.findByIdAndInitiatorId(eventId, userId)
                .orElseThrow(() -> new EventNotFoundException(eventId));
    }

    @Override
    @Transactional
    public EventDto updateEvent(long userId, long eventId, UserUpdateEventDto update) {
        log.debug("Инициировано обновление события с id {} пользователем с id {}, изменения - {}", eventId, userId, update);
        Event event = findEvent(eventId, userId);
        checkEventNotCanceled(event);
        EventStatus status = changeEventStatus(update);
        updateEventFields(event, update, status);
        Event updatedEvent = eventRepository.save(event);
        log.debug("Обновлено событие {}", updatedEvent);
        return EventMapper.toEventDto(updatedEvent);
    }

    private void checkEventNotCanceled(Event event) {
        if (!event.getStatus().equals(EventStatus.CANCELED) && !event.getStatus().equals(EventStatus.PENDING)) {
            throw new UnavailableUpdateEventException(event.getId());
        }
    }

    private EventStatus changeEventStatus(UserUpdateEventDto update) {
        EventStatus status;

        if (update.getStatus() != null && update.getStatus().equals(UserEventUpdateAction.CANCEL_REVIEW)) {
            status = EventStatus.CANCELED;
        } else {
            status = EventStatus.PENDING;
        }

        return status;
    }

    @Override
    public List<EventShortDto> getPublishedEvents(String text,
                                                  List<Long> categories,
                                                  Boolean paid,
                                                  LocalDateTime rangeStart,
                                                  LocalDateTime rangeEnd,
                                                  boolean onlyAvailable,
                                                  PublicEventSort sort,
                                                  int from,
                                                  int size,
                                                  String ip,
                                                  String uri) {
        log.debug("Инициировано получение опубликованных событий");
        checkDateRange(rangeStart, rangeEnd);

        LocalDateTime start = rangeStart;
        if (rangeStart == null && rangeEnd == null) {
            start = LocalDateTime.now();
        }

        Specification<Event> specification = Specification.<Event>unrestricted()
                .and(UsersEventSearchSpecifications.hasStatus(EventStatus.PUBLISHED))
                .and(UsersEventSearchSpecifications.textContains(text))
                .and(UsersEventSearchSpecifications.categoryIn(categories))
                .and(UsersEventSearchSpecifications.paidEquals(paid))
                .and(UsersEventSearchSpecifications.eventDateFrom(start))
                .and(UsersEventSearchSpecifications.eventDateTo(rangeEnd));

        if (sort == PublicEventSort.VIEWS) {
            List<Event> events = eventRepository.findAll(specification);
            log.debug("Получен список опубликованных событий {}", events);
            List<EventShortDto> dtos = events.stream()
                    .map(EventMapper::toEventDto)
                    .map(EventMapper::toEventShortDto)
                    .toList();
            return getPage(dtos, from, size);
        }

        Pageable pageable = new OffsetPageRequest(from, size, Sort.by("eventDate").ascending());
        Page<Event> eventPage = eventRepository.findAll(specification, pageable);
        List<Event> events = eventPage.getContent();
        log.debug("Получен список опубликованных событий {}", events);
        return events.stream()
                .map(EventMapper::toEventDto)
                .map(EventMapper::toEventShortDto)
                .toList();
    }

    @Override
    public EventDto getPublishedEvent(long userId, long eventId) {
        log.debug("Инициировано получение опубликованного события с id {}", eventId);
        Event result = findEvent(eventId, EventStatus.PUBLISHED);
        recommendationsClient.collect(userId, eventId, ActionTypeProto.ACTION_VIEW);
        return EventMapper.toEventDto(result);
    }

    private Event findEvent(long eventId, EventStatus status) {
        return eventRepository.findByIdAndStatus(eventId, status)
                .orElseThrow(() -> new EventNotFoundException(eventId));
    }

    @Override
    public List<EventDto> searchEvents(List<Long> users,
                                       List<String> states,
                                       List<Long> categories,
                                       String rangeStart,
                                       String rangeEnd,
                                       int from,
                                       int size) {
        log.debug("Инициирован поиск событий");
        Specification<Event> spec = new AdminEventSearchSpecification(users, states, categories, rangeStart, rangeEnd);
        Pageable pageable = new OffsetPageRequest(from, size);
        Page<Event> eventPage = eventRepository.findAll(spec, pageable);
        List<Event> events = eventPage.getContent();
        log.debug("Получен список событий {}", events);
        return events.stream()
                .map(EventMapper::toEventDto)
                .toList();
    }

    @Override
    @Transactional
    public EventDto updateEvent(long eventId, AdminUpdateEventDto update) {
        log.debug("Инициировано обновление события с id {} администратором, изменения - {}", eventId, update);
        Event event = findEvent(eventId);
        EventStatus status = changeEventStatus(event, update);

        //Валидация даты события проходит после изменения статуса для случая изменения данных о событии одновременно с публикацией
        if (event.getPublishedOn() != null) {
            if (update.getEventDate() != null && !update.getEventDate().isAfter(event.getPublishedOn().plusHours(ADMIN_MIN_OFFSET))) {
                throw new EarlyDateException(ADMIN_MIN_OFFSET, event.getEventDate());
            }
            //Обработка случая, если событие изменяется, но не опубликовано
        } else {
            if (update.getEventDate() != null && !update.getEventDate().isAfter(event.getCreatedOn().plusHours(ADMIN_MIN_OFFSET))) {
                throw new EarlyDateException(ADMIN_MIN_OFFSET, event.getEventDate());
            }
        }

        updateEventFields(event, update, status);
        Event updatedEvent = eventRepository.save(event);
        log.debug("Обновлено событие {}", updatedEvent);
        return EventMapper.toEventDto(updatedEvent);
    }

    private EventStatus changeEventStatus(Event event, AdminUpdateEventDto update) {
        EventStatus status;

        if (update.getStatus() != null && update.getStatus().equals(AdminEventUpdateAction.PUBLISH_EVENT)) {
            checkEventNotPublished(event);
            status = EventStatus.PUBLISHED;
            event.setPublishedOn(LocalDateTime.now());
        } else if (update.getStatus() != null && update.getStatus().equals(AdminEventUpdateAction.REJECT_EVENT)) {
            checkEventNotPublished(event);
            status = EventStatus.CANCELED;
        } else {
            status = event.getStatus();
        }

        return status;
    }

    private void checkEventNotPublished(Event event) {
        if (!event.getStatus().equals(EventStatus.PENDING)) {
            throw new UnavailableUpdateEventException(event.getId());
        }
    }

    private Event findEvent(long eventId) {
        return eventRepository.findById(eventId)
                .orElseThrow(() -> new EventNotFoundException(eventId));
    }

    private <T> List<T> getPage(List<T> source, int from, int size) {
        if (from >= source.size()) {
            return List.of();
        }

        int toIndex = Math.min(from + size, source.size());
        return source.subList(from, toIndex);
    }

    private void checkDateRange(LocalDateTime rangeStart, LocalDateTime rangeEnd) {
        if (rangeStart != null && rangeEnd != null && rangeStart.isAfter(rangeEnd)) {
            throw new WrongDateIntervalException("rangeStart must be before rangeEnd");
        }
    }

    private void updateEventFields(Event event, EventUpdateCommon update, EventStatus status) {
        if (update.getAnnotation() != null && !update.getAnnotation().isEmpty()) {
            event.setAnnotation(update.getAnnotation());
        }
        if (update.getDescription() != null && !update.getDescription().isEmpty()) {
            event.setDescription(update.getDescription());
        }
        if (update.getEventDate() != null) {
            event.setEventDate(update.getEventDate());
        }
        if (update.getLocation() != null) {
            LocationEmbeddable location = LocationMapper.toLocationEmbeddable(update.getLocation());
            event.setLocation(location);
        }

        if (update.getPaid() != null) {
            event.setPaid(update.getPaid());
        }

        if (update.getAnnotation() != null && !update.getAnnotation().isEmpty()) {
            event.setAnnotation(update.getAnnotation());
        }

        if (update.getParticipantLimit() != null) {
            event.setParticipantLimit(update.getParticipantLimit());
        }

        if (update.getRequestModeration() != null) {
            event.setRequestModeration(update.getRequestModeration());
        }

        event.setStatus(status);

        if (update.getTitle() != null && !update.getTitle().isEmpty()) {
            event.setTitle(update.getTitle());
        }
    }

    @Override
    public InternalEventDto getEventInternal(long eventId) {
        log.debug("Инициировано получение события с id {}", eventId);
        Event event = findEvent(eventId);
        log.debug("Получено событие {}", event);
        return EventMapper.toInternalEventDto(event);
    }

    private void checkEventsPresent(List<Long> ids, List<Event> events) {
        Set<Long> foundIds = events.stream()
                .map(Event::getId)
                .collect(Collectors.toSet());
        List<Long> missingIds = ids.stream()
                .filter(id -> !foundIds.contains(id))
                .toList();
        if (!missingIds.isEmpty()) {
            throw new EventNotFoundException(missingIds.getFirst());
        }
    }

    @Override
    public List<EventShortDto> getEventShortDtosByIds(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        List<Event> result = eventRepository.findByIdIn(ids);
        checkEventsPresent(ids, result);

        Map<Long, Double> ratingsByEventId = recommendationsClient.getInteractionsCount(ids)
                .collect(Collectors.toMap(
                        RecommendedEventProto::getEventId,
                        RecommendedEventProto::getScore
                ));

        Map<Long, Long> confirmedByEventId = eventRequestClient.getConfirmedRequestsCount(ids);

        Map<Long, CategoryDto> categoriesById = new HashMap<>();
        result.stream()
                .map(Event::getCategoryId)
                .distinct()
                .forEach(id -> categoryRepository.findById(id)
                        .map(CategoryMapper::toCategoryDto)
                        .ifPresent(cat -> categoriesById.put(id, cat)));

        Map<Long, EventUserDto> initiatorsById = new HashMap<>();
        result.stream()
                .map(Event::getInitiatorId)
                .distinct()
                .forEach(id -> initiatorsById.put(id, eventUserClient.getUserById(id)));

        return result.stream()
                .map(event -> {
                    EventDto dto = EventMapper.toEventDto(event);
                    dto.setCategory(categoriesById.get(event.getCategoryId()));
                    dto.setInitiator(initiatorsById.get(event.getInitiatorId()));
                    dto.setLocation(LocationMapper.toLocation(event.getLocation()));
                    dto.setConfirmedRequests(confirmedByEventId.getOrDefault(event.getId(), 0L).intValue());
                    dto.setRating(ratingsByEventId.getOrDefault(event.getId(), 0.0));
                    return EventMapper.toEventShortDto(dto);
                })
                .toList();
    }


    @Override
    public List<RatedEventDto> getRecommendations(long userId) {
        Stream<RecommendedEventProto> recommendations = recommendationsClient.getRecommendationsForUser(
                userId,
                RECOMMENDATIONS_MAX
        );
        Map<Long, Double> eventIdScores = recommendations.collect(
                Collectors.toMap(
                        RecommendedEventProto::getEventId,
                        RecommendedEventProto::getScore
                )
        );
        List<Event> events = eventRepository.findByIdIn(eventIdScores.keySet().stream().toList());
        return events.stream()
                .map(event -> {
                    RatedEventDto ratedEventDto = EventMapper.toRatedEventDto(event);
                    ratedEventDto.setRating(eventIdScores.get(event.getId()));
                    return ratedEventDto;
                })
                .sorted(Comparator.comparing(RatedEventDto::getRating).reversed())
                .toList();
    }

    @Override
    public void addLike(long userId, long eventId) {
        if (!eventRequestClient.userAttendEvent(userId, eventId)) {
            throw new UserNotAttendEventException(userId, eventId);
        }
        recommendationsClient.collect(userId, eventId, ActionTypeProto.ACTION_LIKE);
    }
}
