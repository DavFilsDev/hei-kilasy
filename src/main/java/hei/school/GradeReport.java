package hei.school;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Grade transcript of a student.
 */
@Component
public class GradeReport {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    public static BigDecimal penalizedGrade(BigDecimal rawPoints, BigDecimal maxPoints,
                                            LocalDate deadline, LocalDateTime submittedAt) {
        BigDecimal grade = rawPoints.multiply(new BigDecimal("20")).divide(maxPoints, 1, RoundingMode.HALF_UP);
        if (deadline == null) {
            return grade;
        }
        long daysLate = ChronoUnit.DAYS.between(deadline, submittedAt.toLocalDate());
        if (daysLate <= 0) {
            return grade;
        }
        long penaltyPercent = Math.min(daysLate * 10L, 50L);
        return grade.multiply(BigDecimal.valueOf(100L - penaltyPercent))
                .divide(new BigDecimal("100"), 1, RoundingMode.HALF_UP)
                .max(BigDecimal.ZERO);
    }

    public Map<String, Object> build(long studentId) {
        List<Map<String, Object>> students = jdbcTemplate.queryForList("SELECT * FROM student WHERE id = ?", studentId);
        if (students.isEmpty()) {
            return null;
        }
        Map<String, Object> student = students.get(0);

        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT e.title, e.deadline, e.max_points, e.duration_minutes, s.id AS submission_id, s.submitted_at, "
                        + "s.raw_points, s.feedback, es.started_at "
                        + "FROM exercise e LEFT JOIN submission s ON s.exercise_id = e.id AND s.student_id = ? "
                        + "LEFT JOIN exercise_start es ON es.exercise_id = e.id AND es.student_id = ? "
                        + "ORDER BY e.deadline NULLS LAST",
                studentId, studentId);

        List<Map<String, Object>> lines = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        int graded = 0;
        for (Map<String, Object> row : rows) {
            Map<String, Object> line = new LinkedHashMap<>();
            LocalDate deadline = row.get("deadline") == null
                    ? null : ((Date) row.get("deadline")).toLocalDate();
            Integer durationMinutes = (Integer) row.get("duration_minutes");
            Timestamp submitted = (Timestamp) row.get("submitted_at");
            line.put("exercise", row.get("title"));
            line.put("deadline", deadline);
            if (durationMinutes != null) {
                line.put("durationMinutes", durationMinutes);
                if (row.get("started_at") == null) {
                    line.put("usedMinutes", null);
                } else {
                    LocalDateTime startedAt = ((Timestamp) row.get("started_at")).toLocalDateTime();
                    LocalDateTime usedUntil = submitted == null ? LocalDateTime.now() : submitted.toLocalDateTime();
                    line.put("startedAt", startedAt);
                    line.put("usedMinutes", Duration.between(startedAt, usedUntil).toMinutes());
                }
            }

            if (row.get("submission_id") == null) {
                if (deadline != null && deadline.isBefore(LocalDate.now())) {
                    line.put("status", "NON RENDU");
                } else {
                    line.put("status", "À RENDRE");
                }
                line.put("grade", null);
            } else {
                LocalDateTime submittedAt = submitted.toLocalDateTime();
                line.put("submittedAt", submittedAt);
                line.put("late", deadline != null && submittedAt.toLocalDate().isAfter(deadline));
                if (row.get("raw_points") == null) {
                    line.put("status", "EN ATTENTE DE CORRECTION");
                    line.put("grade", null);
                } else {
                    BigDecimal grade = penalizedGrade(
                            (BigDecimal) row.get("raw_points"),
                            (BigDecimal) row.get("max_points"),
                            deadline, submittedAt);
                    line.put("status", "CORRIGÉ");
                    line.put("grade", grade);
                    line.put("feedback", row.get("feedback"));
                    total = total.add(grade);
                    graded++;
                }
            }
            lines.add(line);
        }

        Map<String, Object> report = new LinkedHashMap<>();
        report.put("reference", student.get("reference"));
        report.put("student", student.get("full_name"));
        report.put("email", student.get("email"));
        report.put("cohort", student.get("cohort"));
        report.put("exercises", lines);
        report.put("average", graded == 0 ? null : total.divide(new BigDecimal(graded), 2, RoundingMode.HALF_UP));
        return report;
    }
}
