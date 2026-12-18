package ru.practicum.explorewithme.request.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.practicum.ewm.stats.proto.message.ActionTypeProto;
import ru.practicum.explorewithme.common.dto.EventStatus;
import ru.practicum.explorewithme.common.dto.RequestStatus;
import ru.practicum.explorewithme.request.dto.ChangedRequestStatusesDto;
import ru.practicum.explorewithme.request.dto.RequestDto;
import ru.practicum.explorewithme.request.dto.UpdateRequestStatusDto;
import ru.practicum.explorewithme.request.entity.Request;
import ru.practicum.explorewithme.request.exception.ConfirmedRequestException;
import ru.practicum.explorewithme.request.exception.DuplicatedIdsException;
import ru.practicum.explorewithme.request.exception.EventNotFoundException;
import ru.practicum.explorewithme.request.exception.UnavailableUpdateRequestException;
import ru.practicum.explorewithme.request.feign.RequestEventClient;
import ru.practicum.explorewithme.request.feign.dto.RequestEventDto;
import ru.practicum.explorewithme.request.repository.RequestRepository;
import ru.practicum.explorewithme.stats.client.RecommendationsClient;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.AssertionsForClassTypes.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
public class RequestServiceImplTest {
    @Mock
    private RequestRepository requestRepository;

    @Mock
    private RequestEventClient requestEventClient;

    @Mock
    private RecommendationsClient recommendationsClient;

    @InjectMocks
    private RequestServiceImpl requestService;

    private static final long EVENT_ID = 1L;
    private static final long USER_ID = 2L;
    private static final long REQUEST_ID = 3L;
    private static final long INITIATOR_ID = 99L;

    @Test
    void create_success() {
        RequestEventDto event = RequestEventDto.builder()
                .id(EVENT_ID)
                .initiatorId(INITIATOR_ID)
                .status(EventStatus.PUBLISHED)
                .participantLimit(10)
                .requestModeration(false)
                .build();

        Request savedRequest = Request.builder()
                .id(REQUEST_ID)
                .created(LocalDateTime.now())
                .eventId(EVENT_ID)
                .requesterId(USER_ID)
                .status(RequestStatus.CONFIRMED)
                .build();

        doNothing().when(recommendationsClient).collect(anyLong(), anyLong(), any(ActionTypeProto.class));
        when(requestRepository.existsByEventIdAndRequesterId(anyLong(), anyLong())).thenReturn(false);
        when(requestEventClient.getEventById(anyLong())).thenReturn(event);
        when(requestRepository.save(any(Request.class))).thenReturn(savedRequest);

        RequestDto dto = requestService.create(USER_ID, EVENT_ID);

        assertThat(dto.getId()).isEqualTo(REQUEST_ID);
        assertThat(dto.getStatus()).isEqualTo(RequestStatus.CONFIRMED);
        verify(requestRepository, times(1)).existsByEventIdAndRequesterId(EVENT_ID, USER_ID);
        verify(requestEventClient, times(1)).getEventById(EVENT_ID);
        verify(requestRepository, times(1)).save(any(Request.class));
    }

    @Test
    void create_duplicateRequest_throws() {
        when(requestRepository.existsByEventIdAndRequesterId(anyLong(), anyLong())).thenReturn(true);

        assertThatThrownBy(() -> requestService.create(USER_ID, EVENT_ID))
                .isInstanceOf(DuplicatedIdsException.class);

        verify(requestRepository, times(1)).existsByEventIdAndRequesterId(EVENT_ID, USER_ID);
        verify(requestEventClient, never()).getEventById(anyLong());
    }

    @Test
    void create_unpublishedEvent_throws() {
        RequestEventDto event = RequestEventDto.builder()
                .id(EVENT_ID)
                .initiatorId(INITIATOR_ID)
                .status(EventStatus.PENDING)
                .participantLimit(10)
                .build();

        when(requestRepository.existsByEventIdAndRequesterId(anyLong(), anyLong())).thenReturn(false);
        when(requestEventClient.getEventById(anyLong())).thenReturn(event);

        assertThatThrownBy(() -> requestService.create(USER_ID, EVENT_ID))
                .isInstanceOf(UnavailableUpdateRequestException.class);

        verify(requestRepository, times(1)).existsByEventIdAndRequesterId(EVENT_ID, USER_ID);
        verify(requestEventClient, times(1)).getEventById(EVENT_ID);
    }

    @Test
    void create_eventLimitReached_throws() {
        when(requestRepository.countByEventIdAndStatus(EVENT_ID, RequestStatus.CONFIRMED)).thenReturn(5L);
        RequestEventDto event = RequestEventDto.builder()
                .id(EVENT_ID)
                .status(EventStatus.PUBLISHED)
                .initiatorId(INITIATOR_ID)
                .participantLimit(5)
                .requestModeration(true)
                .build();

        when(requestRepository.existsByEventIdAndRequesterId(anyLong(), anyLong())).thenReturn(false);
        when(requestEventClient.getEventById(anyLong())).thenReturn(event);

        assertThatThrownBy(() -> requestService.create(USER_ID, EVENT_ID))
                .isInstanceOf(UnavailableUpdateRequestException.class);

        verify(requestRepository, times(1)).existsByEventIdAndRequesterId(EVENT_ID, USER_ID);
        verify(requestEventClient, times(1)).getEventById(EVENT_ID);
    }

    @Test
    void cancelRequest_confirmedStatus_throws() {
        Request request = new Request();
        request.setId(REQUEST_ID);
        request.setStatus(RequestStatus.CONFIRMED);

        when(requestRepository.findById(anyLong())).thenReturn(Optional.of(request));

        assertThatThrownBy(() -> requestService.cancelRequest(USER_ID, REQUEST_ID))
                .isInstanceOf(ConfirmedRequestException.class)
                .hasMessageContaining("status");

        verify(requestRepository, times(1)).findById(REQUEST_ID);
        verify(requestRepository, never()).save(any(Request.class));
    }

    @Test
    void cancelRequest_success() {
        RequestEventDto event = RequestEventDto.builder()
                .id(EVENT_ID)
                .initiatorId(INITIATOR_ID)
                .status(EventStatus.PUBLISHED)
                .build();
        Request request = Request.builder()
                .id(REQUEST_ID)
                .status(RequestStatus.PENDING)
                .eventId(event.getId())
                .requesterId(USER_ID)
                .build();

        when(requestRepository.findById(anyLong())).thenReturn(Optional.of(request));
        when(requestRepository.save(any(Request.class))).thenReturn(request);

        RequestDto dto = requestService.cancelRequest(USER_ID, REQUEST_ID);

        assertThat(dto.getStatus()).isEqualTo(RequestStatus.CANCELED);
        verify(requestRepository, times(1)).findById(REQUEST_ID);
        verify(requestRepository, times(1)).save(request);
    }

    @Test
    void getEventRequests_returnsRequests_whenUserIsInitiator() {
        RequestEventDto event = RequestEventDto.builder()
                .id(EVENT_ID)
                .initiatorId(INITIATOR_ID)
                .build();
        Request request = Request.builder()
                .id(REQUEST_ID)
                .eventId(EVENT_ID)
                .requesterId(USER_ID)
                .status(RequestStatus.PENDING)
                .created(LocalDateTime.now())
                .build();

        when(requestEventClient.getEventById(EVENT_ID)).thenReturn(event);
        when(requestRepository.findByEventId(EVENT_ID)).thenReturn(List.of(request));

        List<RequestDto> result = requestService.getEventRequests(INITIATOR_ID, EVENT_ID);

        assertThat(result).hasSize(1);
        assertThat(result.getFirst().getId()).isEqualTo(REQUEST_ID);
    }

    @Test
    void getEventRequests_throwsNotFound_whenUserIsNotInitiator() {
        RequestEventDto event = RequestEventDto.builder()
                .id(EVENT_ID)
                .initiatorId(INITIATOR_ID)
                .build();

        when(requestEventClient.getEventById(EVENT_ID)).thenReturn(event);

        assertThatThrownBy(() -> requestService.getEventRequests(USER_ID, EVENT_ID))
                .isInstanceOf(EventNotFoundException.class);
    }

    @Test
    void updateRequestStatuses_confirmsSomeAndRejectsOthers_whenLimitReached() {
        RequestEventDto event = RequestEventDto.builder()
                .id(EVENT_ID)
                .initiatorId(INITIATOR_ID)
                .participantLimit(3)
                .requestModeration(true)
                .build();

        Request req1 = Request.builder().id(1L).eventId(EVENT_ID).status(RequestStatus.PENDING).build();
        Request req2 = Request.builder().id(2L).eventId(EVENT_ID).status(RequestStatus.PENDING).build();
        Request req3 = Request.builder().id(3L).eventId(EVENT_ID).status(RequestStatus.PENDING).build();

        UpdateRequestStatusDto update = UpdateRequestStatusDto.builder()
                .requestIds(List.of(1L, 2L, 3L))
                .status(RequestStatus.CONFIRMED)
                .build();

        when(requestEventClient.getEventById(EVENT_ID)).thenReturn(event);
        when(requestRepository.countByEventIdAndStatus(EVENT_ID, RequestStatus.CONFIRMED)).thenReturn(2L);
        when(requestRepository.findByIdIn(List.of(1L))).thenReturn(List.of(req1));
        when(requestRepository.findByIdIn(List.of(2L, 3L))).thenReturn(List.of(req2, req3));

        ChangedRequestStatusesDto result = requestService.updateRequestStatuses(INITIATOR_ID, EVENT_ID, update);

        assertThat(result.getConfirmedRequests()).hasSize(1);
        assertThat(result.getConfirmedRequests().getFirst().getId()).isEqualTo(1L);
        assertThat(result.getRejectedRequests()).hasSize(2);
        assertThat(req1.getStatus()).isEqualTo(RequestStatus.CONFIRMED);
        assertThat(req2.getStatus()).isEqualTo(RequestStatus.REJECTED);
        assertThat(req3.getStatus()).isEqualTo(RequestStatus.REJECTED);
    }

    @Test
    void updateRequestStatuses_throwsConflict_whenNoSpotsAvailable() {
        RequestEventDto event = RequestEventDto.builder()
                .id(EVENT_ID)
                .initiatorId(INITIATOR_ID)
                .participantLimit(2)
                .requestModeration(true)
                .build();

        UpdateRequestStatusDto update = UpdateRequestStatusDto.builder()
                .requestIds(List.of(1L, 2L))
                .status(RequestStatus.CONFIRMED)
                .build();

        when(requestEventClient.getEventById(EVENT_ID)).thenReturn(event);
        when(requestRepository.countByEventIdAndStatus(EVENT_ID, RequestStatus.CONFIRMED)).thenReturn(2L);

        assertThatThrownBy(() -> requestService.updateRequestStatuses(INITIATOR_ID, EVENT_ID, update))
                .isInstanceOf(UnavailableUpdateRequestException.class);
    }

    @Test
    void getConfirmedRequestsCountInternal_returnsMap() {
        List<Object[]> rows = List.of(
                new Object[]{1L, 5L},
                new Object[]{2L, 3L}
        );
        when(requestRepository.countRequestsByEventIdsAndStatus(List.of(1L, 2L), RequestStatus.CONFIRMED))
                .thenReturn(rows);

        Map<Long, Long> result = requestService.getConfirmedRequestsCountInternal(List.of(1L, 2L));

        assertThat(result).containsEntry(1L, 5L).containsEntry(2L, 3L);
    }
}
