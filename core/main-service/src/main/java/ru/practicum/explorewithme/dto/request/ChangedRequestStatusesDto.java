package ru.practicum.explorewithme.dto.request;

import lombok.Builder;
import lombok.Data;

import java.util.List;

@Builder
@Data
public class ChangedRequestStatusesDto {
    List<RequestDto> confirmedRequests;
    List<RequestDto> rejectedRequests;
}
