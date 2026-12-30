package com.mycompany.examgenai_backend.dto;

import com.mycompany.examgenai_backend.enums.QuestionType;
import com.mycompany.examgenai_backend.enums.DifficultyLevel;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.List;
import java.math.BigDecimal;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class QuestionCreateDTO {

    @NotBlank(message = "Le libellé de la question est obligatoire")
    private String statement;

    @NotNull(message = "Le type de question est obligatoire")
    private QuestionType questionType;

    @NotNull(message = "La difficulté est obligatoire")
    private DifficultyLevel difficulty;

    @NotNull(message = "Le nombre de points est obligatoire")
    @DecimalMin(value = "0.5", inclusive = true, message = "Le nombre de points doit être >= 0.5")
    private BigDecimal points;

    private List<String> options;

    @NotBlank(message = "La réponse correcte est obligatoire")
    private String correctAnswer;

    private String explanation;

    @NotNull(message = "L'identifiant de l'examen est obligatoire")
    private Long examId;
}