package ru.practicum.explorewithme.dto.comment;

import jakarta.validation.constraints.NotBlank;
import lombok.Builder;
import lombok.Data;

@Builder
@Data
public class NewCommentDto {
    @NotBlank
    private String text;
}
