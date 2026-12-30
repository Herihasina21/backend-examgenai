package com.mycompany.examgenai_backend.service;

import com.mycompany.examgenai_backend.dto.ExamGenerationRequestDTO;
import com.mycompany.examgenai_backend.dto.gemini.GeneratedQuestionDTO;
import com.mycompany.examgenai_backend.entity.Chapter;
import com.mycompany.examgenai_backend.entity.Question;
import com.mycompany.examgenai_backend.enums.DifficultyLevel;
import com.mycompany.examgenai_backend.enums.QuestionType;
import com.mycompany.examgenai_backend.exception.BadRequestException;
import com.mycompany.examgenai_backend.exception.ResourceNotFoundException;
import com.mycompany.examgenai_backend.mapper.QuestionMapper;
import com.mycompany.examgenai_backend.repository.ChapterRepository;
import com.mycompany.examgenai_backend.repository.ExamRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ExamServiceTest {

    @Mock
    private ExamRepository examRepository;

    @Mock
    private ChapterRepository chapterRepository;

    @Mock
    private GeminiService geminiService;

    @Mock
    private QuestionMapper questionMapper;

    @InjectMocks
    private ExamService examService;

    @Test
    void generateExam_chapitreInexistantLeve404() {
        ExamGenerationRequestDTO request = buildRequest();
        request.setChapterId(99L);

        when(chapterRepository.findById(99L)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> examService.generateExam(request));
    }

    @Test
    void generateExam_chapitreSansContenuLeve400() {
        Chapter chapter = new Chapter();
        chapter.setId(1L);
        chapter.setContent(ChapterExtractor.EMPTY_CONTENT_FALLBACK);

        when(chapterRepository.findById(1L)).thenReturn(Optional.of(chapter));

        assertThrows(BadRequestException.class, () -> examService.generateExam(buildRequest()));
    }

    @Test
    void distributePoints_faitToujoursUnTotalDe20() {
        var questions = new ArrayList<GeneratedQuestionDTO>();
        for (int i = 0; i < 30; i++) {
            var question = new GeneratedQuestionDTO();
            question.setQuestionType(QuestionType.QCM);
            question.setDifficultyLevel(i % 3 == 0
                    ? DifficultyLevel.HARD
                    : i % 2 == 0 ? DifficultyLevel.MEDIUM : DifficultyLevel.EASY);
            questions.add(question);
        }

        var points = ExamService.distributePoints(questions, DifficultyLevel.MEDIUM);
        var total = points.stream()
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        assertEquals(new BigDecimal("20.0"), total);
        assertEquals(30, points.size());
    }

    @Test
    void normalizePreserving_gardeLePointModifieEtRetombeSur20() {
        var questions = new ArrayList<Question>();
        for (int i = 1; i <= 3; i++) {
            var question = new Question();
            question.setId((long) i);
            question.setQuestionType(QuestionType.QCM);
            question.setDifficulty(DifficultyLevel.MEDIUM);
            question.setPoints(new BigDecimal("2"));
            questions.add(question);
        }
        questions.get(1).setPoints(new BigDecimal("5"));

        ExamService.normalizeExamPointsPreserving(
                questions,
                DifficultyLevel.MEDIUM,
                2L);

        var total = questions.stream()
                .map(Question::getPoints)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        assertEquals(new BigDecimal("5"), questions.get(1).getPoints());
        assertEquals(0, total.compareTo(new BigDecimal("20")));
    }

    private ExamGenerationRequestDTO buildRequest() {
        ExamGenerationRequestDTO request = new ExamGenerationRequestDTO();
        request.setExamTitle("Examen test");
        request.setChapterId(1L);
        request.setNumberOfQuestions(3);
        request.setDurationMinutes(30);
        return request;
    }
}
