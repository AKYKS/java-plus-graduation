package ru.practicum.explorewithme.request.service;

import ru.practicum.explorewithme.request.dto.ChangedRequestStatusesDto;
import ru.practicum.explorewithme.request.dto.RequestDto;
import ru.practicum.explorewithme.request.dto.UpdateRequestStatusDto;

import java.util.List;
import java.util.Map;

public interface RequestService {
    Map<Long, Long> getConfirmedRequestsCountInternal(List<Long> eventIds);

    List<RequestDto> getEventRequests(long userId, long eventId);

    ChangedRequestStatusesDto updateRequestStatuses(long userId, long eventId, UpdateRequestStatusDto update);

    RequestDto create(long userId, long eventId);

    RequestDto cancelRequest(long userId, long requestId);

    List<RequestDto> getUserRequests(long requesterId);

    Boolean userAttendEventInternal(long userId, long eventId);
}
