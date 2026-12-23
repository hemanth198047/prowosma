package com.prowosma.backend.hr.learn;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.*;

/** Courses, paths and enrolments. Every document carries the workspace id. */
public final class LearnModels {
    private LearnModels() { }

    @Data @Document("lms_courses")
    public static class Course {
        @Id private String id; private String organizationId; private String title; private String category; private String description;
        private List<Lesson> lessons = new ArrayList<>(); private List<Question> questions = new ArrayList<>();
        /** Percent of quiz questions that must be right. */
        private int passMark = 70; private int maxAttempts = 5;
        /** Must be completed by everyone it is assigned to. */
        private boolean mandatory; private boolean compliance;
        /** Months a pass stays valid. 0 means it doesn't expire. */
        private int validityMonths; private int estimatedMinutes;
        /** DRAFT | PUBLISHED | ARCHIVED */
        private String status = "DRAFT"; private int version = 1; private String ownerEmail; private Instant createdAt; private Instant updatedAt;
    }
    @Data public static class Lesson { private String id; private String title; /** TEXT | VIDEO_LINK */ private String kind = "TEXT"; private String content; private String url; }
    @Data public static class Question { private String id; private String prompt; private List<String> options = new ArrayList<>(); private int correctIndex; private String explanation; }

    @Data @Document("lms_paths")
    public static class Path { @Id private String id; private String organizationId; private String title; private String description; private List<String> courseIds = new ArrayList<>(); private String createdBy; private Instant createdAt; }

    @Data @Document("lms_enrollments")
    public static class Enrollment {
        /** courseId:employeeId */
        @Id private String id; private String organizationId; private String courseId; private String employeeId; private String courseTitle; private int courseVersion;
        /** ENROLLED | IN_PROGRESS | PASSED | EXPIRED */
        private String status = "ENROLLED";
        private String assignedBy; private String dueDate; private Instant enrolledAt;
        private List<String> doneLessons = new ArrayList<>(); private List<Attempt> attempts = new ArrayList<>();
        private Integer bestScore; private Instant passedAt; private String certificateNo; private String expiresOn;
    }
    @Data public static class Attempt { private Instant at; private int score; private boolean passed; }
}
