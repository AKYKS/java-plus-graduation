package ru.practicum.explorewithme.compilations.dto;

import lombok.Builder;
import lombok.Data;
import lombok.Setter;
import ru.practicum.explorewithme.event.dto.EventShortDto;

import java.util.ArrayList;
import java.util.List;

@Builder
@Data
public class CompilationDto {
    @Setter
    @Builder.Default
    private List<EventShortDto> events = new ArrayList<>();
    private long id;
    private boolean pinned;
    private String title;
}
