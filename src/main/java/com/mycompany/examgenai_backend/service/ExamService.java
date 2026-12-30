package com.mycompany.examgenai_backend.service;

import com.mycompany.examgenai_backend.dto.ExamDTO;
import com.mycompany.examgenai_backend.dto.ExamGenerationRequestDTO;
import com.mycompany.examgenai_backend.dto.gemini.GeneratedAnswerDTO;
import com.mycompany.examgenai_backend.dto.gemini.GeneratedExamResponseDTO;
import com.mycompany.examgenai_backend.dto.gemini.GeneratedQuestionDTO;
import com.mycompany.examgenai_backend.entity.Chapter;
import com.mycompany.examgenai_backend.entity.Course;
import com.mycompany.examgenai_backend.entity.Exam;
import com.mycompany.examgenai_backend.entity.Question;
import com.mycompany.examgenai_backend.enums.DifficultyLevel;
import com.mycompany.examgenai_backend.enums.QuestionType;
import com.mycompany.examgenai_backend.exception.BadRequestException;
import com.mycompany.examgenai_backend.exception.ResourceNotFoundException;
import com.mycompany.examgenai_backend.mapper.QuestionMapper;
import com.mycompany.examgenai_backend.repository.ChapterRepository;
import com.mycompany.examgenai_backend.repository.CourseRepository;
import com.mycompany.examgenai_backend.repository.ExamRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

@Service
@Transactional
public class ExamService {

    @Autowired
    private ExamRepository examRepository;

    @Autowired
    private ChapterRepository chapterRepository;

    @Autowired
    private CourseRepository courseRepository;

    @Autowired
    private GeminiService geminiService;

    @Autowired
    private QuestionMapper questionMapper;

    public ExamDTO generateExam(ExamGenerationRequestDTO request) {
        validateGenerationRequest(request);

        var difficulty = request.getDifficultyLevel() != null ? request.getDifficultyLevel() : DifficultyLevel.MEDIUM;
        var questionTypes = resolveQuestionTypes(request.getQuestionTypes());
        var numberOfQuestions = request.getNumberOfQuestions();

        Exam exam = new Exam();
        exam.setTitle(request.getExamTitle());
        exam.setDescription(request.getExamDescription());
        exam.setDurationMinutes(request.getDurationMinutes());
        exam.setDifficultyLevel(difficulty);

        GeneratedExamResponseDTO generated;

        if (request.getChapterId() != null) {
            // Génération classique : un seul chapitre
            Chapter chapter = chapterRepository.findById(request.getChapterId())
                    .orElseThrow(() -> new ResourceNotFoundException(
                            "Chapitre introuvable. Vérifiez la sélection et réessayez."));

            validateChapterContent(chapter.getContent());

            generated = geminiService.generateQuestions(
                    chapter.getTitle(),
                    chapter.getContent(),
                    numberOfQuestions,
                    questionTypes,
                    difficulty
            );

            exam.setChapter(chapter);
            exam.setCourse(chapter.getCourse());
        } else {
            // Génération sur "toutes les chapitres" d'un cours
            Course course = courseRepository.findById(request.getCourseId())
                    .orElseThrow(() -> new ResourceNotFoundException(
                            "Cours introuvable. Vérifiez la sélection et réessayez."));

            List<Chapter> chapters = chapterRepository.findByCourseId(course.getId());
            if (chapters.isEmpty()) {
                throw new BadRequestException(
                        "Ce cours ne contient aucun chapitre exploitable pour la génération.");
            }

            String combinedContent = buildCombinedContent(chapters);
            validateChapterContent(combinedContent);

            generated = geminiService.generateQuestions(
                    course.getTitle(),
                    combinedContent,
                    numberOfQuestions,
                    questionTypes,
                    difficulty
            );

            exam.setChapter(null);
            exam.setCourse(course);
        }

        List<Question> questions = buildQuestions(generated.getQuestions(), exam, difficulty);
        exam.setQuestions(questions);
        exam.setTotalQuestions(questions.size());

        Exam savedExam = examRepository.save(exam);
        return toExamDTO(savedExam);
    }

    public Optional<ExamDTO> getExamById(Long id) {
        return examRepository.findById(id).map(this::toExamDTO);
    }

    public List<ExamDTO> getAllExams() {
        return examRepository.findAll().stream()
                .map(this::toExamDTO)
                .collect(Collectors.toList());
    }

    public List<ExamDTO> getExamsByChapter(Long chapterId) {
        return examRepository.findByChapterId(chapterId).stream()
                .map(this::toExamDTO)
                .collect(Collectors.toList());
    }

    public List<ExamDTO> getExamsByCourse(Long courseId) {
        return examRepository.findByCourseId(courseId).stream()
                .map(this::toExamDTO)
                .collect(Collectors.toList());
    }

    public void deleteExam(Long id) {
        if (!examRepository.existsById(id)) {
            throw new ResourceNotFoundException(
                    "Cet examen est introuvable. Il a peut-être déjà été supprimé.");
        }
        examRepository.deleteById(id);
    }

    private void validateGenerationRequest(ExamGenerationRequestDTO request) {
        if (request.getExamTitle() == null || request.getExamTitle().isBlank()) {
            throw new BadRequestException("Le titre de l'examen est obligatoire.");
        }
        if (request.getChapterId() == null && request.getCourseId() == null) {
            throw new BadRequestException("Choisissez un chapitre ou un cours pour générer l'examen.");
        }
        if (request.getNumberOfQuestions() == null || request.getNumberOfQuestions() < 1) {
            throw new BadRequestException("Le nombre de questions doit être au moins 1.");
        }
        if (request.getDurationMinutes() == null || request.getDurationMinutes() < 1) {
            throw new BadRequestException("La durée de l'examen doit être au moins 1 minute.");
        }
    }

    private void validateChapterContent(String content) {
        if (content == null || content.isBlank()) {
            throw new BadRequestException(
                    "Le contenu source ne contient pas de texte exploitable pour la génération.");
        }
        var trimmedContent = content.trim();
        if (ChapterExtractor.EMPTY_CONTENT_FALLBACK.equals(trimmedContent)
                || ChapterExtractor.EMPTY_DOCUMENT_FALLBACK.equals(trimmedContent)
                || "Contenu extrait automatiquement ou vide.".equals(trimmedContent)) {
            throw new BadRequestException(
                    "Le contenu n'a pas encore été extrait. Ré-uploadez le cours.");
        }
    }

    private String buildCombinedContent(List<Chapter> chapters) {
        StringBuilder sb = new StringBuilder();
        for (Chapter chapter : chapters) {
            sb.append("== Chapitre ")
                    .append(chapter.getChapterNumber())
                    .append(" : ")
                    .append(chapter.getTitle())
                    .append(" ==\n");
            sb.append(chapter.getContent() != null ? chapter.getContent() : "");
            sb.append("\n\n");
        }
        return sb.toString().trim();
    }

    private List<QuestionType> resolveQuestionTypes(List<QuestionType> questionTypes) {
        if (questionTypes == null || questionTypes.isEmpty()) {
            return List.of(QuestionType.QCM, QuestionType.TRUE_FALSE, QuestionType.OPEN);
        }
        return questionTypes;
    }

    private List<Question> buildQuestions(List<GeneratedQuestionDTO> generatedQuestions, Exam exam, DifficultyLevel defaultDifficulty) {
        List<Question> questions = new ArrayList<>();
        List<BigDecimal> distributedPoints = distributePoints(generatedQuestions, defaultDifficulty);

        for (int i = 0; i < generatedQuestions.size(); i++) {
            GeneratedQuestionDTO generatedQuestion = generatedQuestions.get(i);
            var options = new ArrayList<String>();
            var correctAnswer = "";

            if (generatedQuestion.getAnswers() != null) {
                for (GeneratedAnswerDTO answer : generatedQuestion.getAnswers()) {
                    if (answer.getAnswerText() == null || answer.getAnswerText().isBlank()) {
                        continue;
                    }
                    options.add(answer.getAnswerText());
                    if (Boolean.TRUE.equals(answer.getIsCorrect()) && correctAnswer.isBlank()) {
                        correctAnswer = answer.getAnswerText();
                    }
                }
            }

            if (correctAnswer.isBlank() && !options.isEmpty()) {
                correctAnswer = options.get(0);
            }
            if (correctAnswer.isBlank()) {
                correctAnswer = "N/A";
            }

            Question question = new Question();
            question.setStatement(generatedQuestion.getQuestionText());
            question.setQuestionType(
                    generatedQuestion.getQuestionType() != null ? generatedQuestion.getQuestionType() : QuestionType.QCM
            );
            var questionDifficulty = generatedQuestion.getDifficultyLevel() != null
                    ? generatedQuestion.getDifficultyLevel()
                    : defaultDifficulty;
            question.setPoints(distributedPoints.get(i));
            question.setDifficulty(
                    questionDifficulty
            );
            question.setOptions(options);
            question.setCorrectAnswer(correctAnswer);
            question.setExam(exam);
            questions.add(question);
        }

        return questions;
    }

    static List<BigDecimal> distributePoints(
            List<GeneratedQuestionDTO> generatedQuestions,
            DifficultyLevel defaultDifficulty) {
        int questionCount = generatedQuestions.size();
        int totalHalfPoints = 40;
        int[] weights = new int[questionCount];
        long weightSum = 0;

        for (int i = 0; i < questionCount; i++) {
            var question = generatedQuestions.get(i);
            var difficulty = question.getDifficultyLevel() != null
                    ? question.getDifficultyLevel()
                    : defaultDifficulty;
            var type = question.getQuestionType() != null
                    ? question.getQuestionType()
                    : QuestionType.QCM;

            int weight = switch (difficulty) {
                case EASY -> 2;
                case MEDIUM -> 4;
                case HARD -> 6;
            };
            if (type == QuestionType.OPEN) {
                weight += 2;
            } else if (type == QuestionType.TRUE_FALSE) {
                weight = Math.max(1, weight - 2);
            }
            weights[i] = weight;
            weightSum += weight;
        }

        int[] allocatedHalfPoints = new int[questionCount];
        int allocatedSum = 0;
        long[] remainders = new long[questionCount];
        for (int i = 0; i < questionCount; i++) {
            var numerator = (long) totalHalfPoints * weights[i];
            allocatedHalfPoints[i] = (int) (numerator / weightSum);
            remainders[i] = numerator % weightSum;
            allocatedSum += allocatedHalfPoints[i];
        }

        for (int remaining = totalHalfPoints - allocatedSum; remaining > 0; remaining--) {
            int selected = -1;
            for (int i = 0; i < questionCount; i++) {
                if (selected == -1
                        || remainders[i] > remainders[selected]
                        || (remainders[i] == remainders[selected] && weights[i] > weights[selected])) {
                    selected = i;
                }
            }
            allocatedHalfPoints[selected]++;
            remainders[selected] = -1;
        }

        var result = new ArrayList<BigDecimal>(questionCount);
        for (int halfPoints : allocatedHalfPoints) {
            result.add(BigDecimal.valueOf(halfPoints).divide(BigDecimal.valueOf(2))
                    .setScale(1));
        }
        return result;
    }

    public static void normalizeExamPoints(List<Question> questions, DifficultyLevel defaultDifficulty) {
        if (questions == null || questions.isEmpty()) {
            return;
        }

        int totalHalfPoints = 40;
        int[] weights = new int[questions.size()];
        long weightSum = 0;
        for (int i = 0; i < questions.size(); i++) {
            var question = questions.get(i);
            var difficulty = question.getDifficulty() != null
                    ? question.getDifficulty()
                    : defaultDifficulty;
            var type = question.getQuestionType() != null
                    ? question.getQuestionType()
                    : QuestionType.QCM;
            int weight = switch (difficulty) {
                case EASY -> 2;
                case MEDIUM -> 4;
                case HARD -> 6;
            };
            if (type == QuestionType.OPEN) {
                weight += 2;
            } else if (type == QuestionType.TRUE_FALSE) {
                weight = Math.max(1, weight - 2);
            }
            weights[i] = weight;
            weightSum += weight;
        }

        int[] allocated = new int[questions.size()];
        long[] remainders = new long[questions.size()];
        int allocatedSum = 0;
        for (int i = 0; i < questions.size(); i++) {
            long numerator = (long) totalHalfPoints * weights[i];
            allocated[i] = (int) (numerator / weightSum);
            remainders[i] = numerator % weightSum;
            allocatedSum += allocated[i];
        }
        for (int remaining = totalHalfPoints - allocatedSum; remaining > 0; remaining--) {
            int selected = 0;
            for (int i = 1; i < questions.size(); i++) {
                if (remainders[i] > remainders[selected]
                        || (remainders[i] == remainders[selected] && weights[i] > weights[selected])) {
                    selected = i;
                }
            }
            allocated[selected]++;
            remainders[selected] = -1;
        }

        for (int i = 0; i < questions.size(); i++) {
            questions.get(i).setPoints(
                    BigDecimal.valueOf(allocated[i]).divide(BigDecimal.valueOf(2)).setScale(1));
        }
    }

    public static void normalizeExamPointsPreserving(
            List<Question> questions,
            DifficultyLevel defaultDifficulty,
            Long preservedQuestionId) {
        if (questions == null || questions.isEmpty()) {
            return;
        }

        Question preserved = questions.stream()
                .filter(question -> question.getId() != null
                        && question.getId().equals(preservedQuestionId))
                .findFirst()
                .orElse(null);
        if (preserved == null) {
            normalizeExamPoints(questions, defaultDifficulty);
            return;
        }

        var preservedPoints = preserved.getPoints();
        if (preservedPoints == null) {
            normalizeExamPoints(questions, defaultDifficulty);
            return;
        }

        var remaining = questions.stream()
                .filter(question -> !question.getId().equals(preservedQuestionId))
                .toList();
        if (remaining.isEmpty()) {
            preserved.setPoints(BigDecimal.valueOf(20).setScale(1));
            return;
        }

        int targetHalfPoints = 40 - preservedPoints.multiply(BigDecimal.valueOf(2)).intValue();
        if (targetHalfPoints < remaining.size()) {
            preserved.setPoints(BigDecimal.valueOf(20 - remaining.size() / 2.0).setScale(1));
            targetHalfPoints = remaining.size();
        }

        int[] weights = new int[remaining.size()];
        long weightSum = 0;
        for (int i = 0; i < remaining.size(); i++) {
            var question = remaining.get(i);
            var difficulty = question.getDifficulty() != null
                    ? question.getDifficulty()
                    : defaultDifficulty;
            var type = question.getQuestionType() != null
                    ? question.getQuestionType()
                    : QuestionType.QCM;
            int weight = switch (difficulty) {
                case EASY -> 2;
                case MEDIUM -> 4;
                case HARD -> 6;
            };
            if (type == QuestionType.OPEN) {
                weight += 2;
            } else if (type == QuestionType.TRUE_FALSE) {
                weight = Math.max(1, weight - 2);
            }
            weights[i] = weight;
            weightSum += weight;
        }

        int[] allocated = new int[remaining.size()];
        long[] remainders = new long[remaining.size()];
        int allocatedSum = remaining.size();
        for (int i = 0; i < remaining.size(); i++) {
            allocated[i] = 1;
        }

        int extraHalfPoints = targetHalfPoints - allocatedSum;
        for (int i = 0; i < remaining.size() && extraHalfPoints > 0; i++) {
            long numerator = (long) extraHalfPoints * weights[i];
            allocated[i] += (int) (numerator / weightSum);
            remainders[i] = numerator % weightSum;
        }

        allocatedSum = java.util.Arrays.stream(allocated).sum();
        for (int remainingExtra = targetHalfPoints - allocatedSum; remainingExtra > 0; remainingExtra--) {
            int selected = 0;
            for (int i = 1; i < remaining.size(); i++) {
                if (remainders[i] > remainders[selected]
                        || (remainders[i] == remainders[selected] && weights[i] > weights[selected])) {
                    selected = i;
                }
            }
            allocated[selected]++;
            remainders[selected] = -1;
        }

        for (int i = 0; i < remaining.size(); i++) {
            remaining.get(i).setPoints(
                    BigDecimal.valueOf(allocated[i]).divide(BigDecimal.valueOf(2)).setScale(1));
        }
    }

    private ExamDTO toExamDTO(Exam exam) {
        ExamDTO dto = new ExamDTO();
        dto.setId(exam.getId());
        dto.setTitle(exam.getTitle());
        dto.setDescription(exam.getDescription());
        dto.setTotalQuestions(exam.getTotalQuestions());
        dto.setDurationMinutes(exam.getDurationMinutes());
        dto.setDifficultyLevel(exam.getDifficultyLevel());
        dto.setCreatedAt(exam.getCreatedAt());

        if (exam.getChapter() != null) {
            dto.setChapterId(exam.getChapter().getId());
            dto.setChapterTitle(exam.getChapter().getTitle());
        }
        if (exam.getCourse() != null) {
            dto.setCourseId(exam.getCourse().getId());
            dto.setCourseTitle(exam.getCourse().getTitle());
        }

        if (exam.getQuestions() != null) {
            dto.setQuestions(exam.getQuestions().stream()
                    .map(questionMapper::toDTO)
                    .collect(Collectors.toList()));
        }

        return dto;
    }
}