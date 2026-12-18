package ru.practicum.explorewithme.event.feign;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;
import java.util.Map;

import static ru.practicum.explorewithme.common.controller.ControllerConstants.*;

@FeignClient(name = "request-service")
public interface EventRequestClient {
    @GetMapping(ACCESS_INTERNAL + URL_REQUESTS + "/confirmed/count")
    Map<Long, Long> getConfirmedRequestsCount(@RequestParam(name = PARAM_IDS) List<Long> eventIds);

    @GetMapping(ACCESS_INTERNAL + URL_REQUESTS + URL_EXISTS)
    Boolean userAttendEvent(
            @RequestParam(name = PARAM_USER_ID) long userId,
            @RequestParam(name = PARAM_EVENT_ID) long eventId
    );
}