package ru.practicum.explorewithme.request.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.practicum.explorewithme.common.dto.EventStatus;
import ru.practicum.explorewithme.common.dto.RequestStatus;
import ru.practicum.explorewithme.request.dto.ChangedRequestStatusesDto;
import ru.practicum.explorewithme.request.dto.RequestDto;
import ru.practicum.explorewithme.request.dto.UpdateRequestStatusDto;
import ru.practicum.explorewithme.request.entity.Request;
import ru.practicum.explorewithme.request.exception.ConfirmedRequestException;
import ru.practicum.explorewithme.request.exception.DuplicatedIdsException;
import ru.practicum.explorewithme.request.exception.EventNotFoundException;
import ru.practicum.explorewithme.request.exception.RequestNotFoundException;
import ru.practicum.explorewithme.request.exception.UnavailableUpdateRequestException;
import ru.practicum.explorewithme.request.feign.RequestEventClient;
import ru.practicum.explorewithme.request.feign.dto.RequestEventDto;
import ru.practicum.explorewithme.request.mapper.RequestMapper;
import ru.practicum.explorewithme.request.repository.RequestRepository;
import ru.practicum.explorewithme.stats.client.RecommendationsClient;
import ru.practicum.ewm.stats.proto.message.ActionTypeProto;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
@Slf4j
public class RequestServiceImpl implements RequestService {
    private final RequestRepository requestRepository;
    private final RequestEventClient requestEventClient;
    private final RecommendationsClient recommendationsClient;

    @Override
    public Map<Long, Long> getConfirmedRequestsCountInternal(List<Long> eventIds) {
        log.debug("Инициирован подсчет подтвержденных запросов для событий с id {}", eventIds);
        if (eventIds == null || eventIds.isEmpty()) {
            return Map.of();
        }
        return requestRepository.countRequestsByEventIdsAndStatus(eventIds, RequestStatus.CONFIRMED).stream()
                .collect(Collectors.toMap(
                        row -> (Long) row[0],
                        row -> (Long) row[1]
                ));
    }

    @Override
    public List<RequestDto> getEventRequests(long userId, long eventId) {
        log.debug("Инициировано получение запросов пользователем с id {} к событию с id {}", userId, eventId);
        RequestEventDto event = requestEventClient.getEventById(eventId);
        checkEventInitiator(event, userId);

        List<Request> requests = requestRepository.findByEventId(eventId);
        log.debug("Получен список запросов {}", requests);
        return requests.stream()
                .map(RequestMapper::toRequestDto)
                .toList();
    }

    @Override
    @Transactional
    public ChangedRequestStatusesDto updateRequestStatuses(long userId, long eventId, UpdateRequestStatusDto update) {
        log.debug("Инициировано обновление статусов запросов пользователем с id {} к событию с id {}, изменения - {}",
                userId, eventId, update);
        RequestEventDto event = requestEventClient.getEventById(eventId);
        checkEventInitiator(event, userId);

        if ((event.getParticipantLimit() == 0 || !event.isRequestModeration())
                && update.getStatus().equals(RequestStatus.CONFIRMED)) {
            List<RequestDto> confirmedRequests = changeStatuses(update.getRequestIds(), RequestStatus.CONFIRMED);
            return ChangedRequestStatusesDto.builder()
                    .confirmedRequests(confirmedRequests)
                    .rejectedRequests(List.of())
                    .build();
        }

        long confirmedCount = requestRepository.countByEventIdAndStatus(eventId, RequestStatus.CONFIRMED);
        long requestsAvailableToConfirm = event.getParticipantLimit() - confirmedCount;
        if (requestsAvailableToConfirm <= 0) {
            throw new UnavailableUpdateRequestException(eventId);
        }

        if (update.getStatus().equals(RequestStatus.CONFIRMED)) {
            List<Long> requestsToConfirm = update.getRequestIds().stream()
                    .limit(requestsAvailableToConfirm)
                    .toList();

            List<Long> requestsToReject = update.getRequestIds().stream()
                    .skip(requestsAvailableToConfirm)
                    .toList();

            List<RequestDto> confirmedRequests = changeStatuses(requestsToConfirm, RequestStatus.CONFIRMED);
            List<RequestDto> rejectedRequests = changeStatuses(requestsToReject, RequestStatus.REJECTED);

            return ChangedRequestStatusesDto.builder()
                    .confirmedRequests(confirmedRequests)
                    .rejectedRequests(rejectedRequests)
                    .build();
        }

        List<RequestDto> rejectedRequests = changeStatuses(update.getRequestIds(), RequestStatus.REJECTED);
        return ChangedRequestStatusesDto.builder()
                .confirmedRequests(List.of())
                .rejectedRequests(rejectedRequests)
                .build();
    }

    private void checkEventInitiator(RequestEventDto event, long userId) {
        if (!event.getInitiatorId().equals(userId)) {
            throw new EventNotFoundException(event.getId());
        }
    }

    private List<RequestDto> changeStatuses(List<Long> requestIds, RequestStatus status) {
        if (requestIds == null || requestIds.isEmpty()) {
            return List.of();
        }
        List<Request> requests = requestRepository.findByIdIn(requestIds);
        checkNonPendingRequests(requests);
        requests.forEach(request -> request.setStatus(status));
        requestRepository.saveAll(requests);
        log.debug("Изменен статус на {} у запросов {}", status, requests);
        return requests.stream()
                .map(RequestMapper::toRequestDto)
                .toList();
    }

    private void checkNonPendingRequests(List<Request> requests) {
        Optional<Long> nonPendingRequestId = requests.stream()
                .filter(request -> !request.getStatus().equals(RequestStatus.PENDING))
                .findFirst()
                .map(Request::getId);
        if (nonPendingRequestId.isPresent()) {
            throw new UnavailableUpdateRequestException(nonPendingRequestId.get());
        }
    }

    @Override
    @Transactional
    public RequestDto create(long userId, long eventId) {
        log.debug("Инициировано создание запроса у пользователя с id {} для события с id {}", userId, eventId);
        checkDuplicatedIds(userId, eventId);
        RequestEventDto event = requestEventClient.getEventById(eventId);
        checkEvent(event, userId);
        Request request = buildRequest(event, userId);
        Request saved = requestRepository.save(request);
        log.debug("Создан запрос {}", saved);
        recommendationsClient.collect(userId, eventId, ActionTypeProto.ACTION_REGISTER);
        return RequestMapper.toRequestDto(saved);
    }

    private void checkDuplicatedIds(long userId, long eventId) {
        if (requestRepository.existsByEventIdAndRequesterId(eventId, userId)) {
            throw new DuplicatedIdsException(eventId, userId);
        }
    }

    private void checkEvent(RequestEventDto event, long userId) {
        if (event.getInitiatorId() == userId) {
            throw new UnavailableUpdateRequestException(event.getId());
        }
        if (!event.getStatus().equals(EventStatus.PUBLISHED)) {
            throw new UnavailableUpdateRequestException(event.getId());
        }
        if (event.getParticipantLimit() != 0) {
            long confirmedCount = requestRepository.countByEventIdAndStatus(event.getId(), RequestStatus.CONFIRMED);
            if (event.getParticipantLimit() - confirmedCount <= 0) {
                throw new UnavailableUpdateRequestException(event.getId());
            }
        }
    }

    private Request buildRequest(RequestEventDto event, Long requesterId) {
        RequestStatus status = chooseRequestStatus(event);
        return Request.builder()
                .created(LocalDateTime.now())
                .eventId(event.getId())
                .requesterId(requesterId)
                .status(status)
                .build();
    }

    private RequestStatus chooseRequestStatus(RequestEventDto requestEventDto) {
        if (requestEventDto.getParticipantLimit() == 0 || !requestEventDto.isRequestModeration()) {
            return RequestStatus.CONFIRMED;
        } else {
            return RequestStatus.PENDING;
        }
    }

    @Override
    @Transactional
    public RequestDto cancelRequest(long userId, long requestId) {
        log.debug("Инициирована отмена запроса с id {} у пользователя с id {}", userId, requestId);
        Request request = findRequest(requestId);
        checkConfirmedStatus(request);
        request.setStatus(RequestStatus.CANCELED);
        Request updated = requestRepository.save(request);
        log.debug("Обновлен запрос {}", updated);
        return RequestMapper.toRequestDto(updated);
    }

    private Request findRequest(long id) {
        return requestRepository.findById(id)
                .orElseThrow(() -> new RequestNotFoundException(id));
    }

    private void checkConfirmedStatus(Request request) {
        if (request.getStatus().equals(RequestStatus.CONFIRMED)) {
            throw new ConfirmedRequestException(request.getId());
        }
    }

    @Override
    public List<RequestDto> getUserRequests(long requesterId) {
        log.debug("Инициировано получение запросов пользователя с id {}", requesterId);
        List<Request> requests = requestRepository.findByRequesterIdOrderByCreatedDesc(requesterId);
        log.debug("Получены запросы пользователя {}", requests);
        return requests.stream()
                .map(RequestMapper::toRequestDto)
                .toList();
    }

    @Override
    public Boolean userAttendEventInternal(long userId, long eventId) {
        return requestRepository.existsByEventIdAndRequesterIdAndStatus(eventId, userId, RequestStatus.CONFIRMED);
    }
}
