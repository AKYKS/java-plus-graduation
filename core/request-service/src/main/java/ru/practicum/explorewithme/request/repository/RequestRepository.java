package ru.practicum.explorewithme.request.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ru.practicum.explorewithme.common.dto.RequestStatus;
import ru.practicum.explorewithme.request.entity.Request;

import java.util.List;

public interface RequestRepository extends JpaRepository<Request, Long> {
    List<Request> findByEventId(long eventId);

    List<Request> findByIdIn(List<Long> requestIds);

    List<Request> findByRequesterIdOrderByCreatedDesc(Long requesterId);

    boolean existsByEventIdAndRequesterId(long eventId, long userId);

    long countByEventIdAndStatus(long eventId, RequestStatus status);

    @Query("SELECT r.eventId, COUNT(r.id) FROM Request r " +
            "WHERE r.eventId IN :eventIds AND r.status = :status " +
            "GROUP BY r.eventId")
    List<Object[]> countRequestsByEventIdsAndStatus(@Param("eventIds") List<Long> eventIds,
                                                    @Param("status") RequestStatus status);

    boolean existsByEventIdAndRequesterIdAndStatus(long eventId, long requesterId, RequestStatus status);
}