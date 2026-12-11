package ru.practicum.explorewithme.dto.compilation;

import lombok.*;
import ru.practicum.explorewithme.dto.event.EventShortDto;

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
