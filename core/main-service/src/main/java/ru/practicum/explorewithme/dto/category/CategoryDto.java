package ru.practicum.explorewithme.dto.category;

import lombok.Builder;
import lombok.Data;

@Builder
@Data
public class CategoryDto {
    private long id;
    private String name;
}
