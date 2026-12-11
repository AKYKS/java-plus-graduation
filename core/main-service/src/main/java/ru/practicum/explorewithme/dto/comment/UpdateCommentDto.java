package ru.practicum.explorewithme.dto.comment;

import jakarta.validation.constraints.NotBlank;
import lombok.Builder;
import lombok.Data;

@Builder
@Data
public class UpdateCommentDto {
    @NotBlank
    private String text;
}
